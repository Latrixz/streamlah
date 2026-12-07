package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

fun ago(ms: Long): String = when { ms < 60_000 -> tr("just now"); ms < 3_600_000 -> tr("{1} min ago", ms / 60_000); ms < 86_400_000 -> tr("{1} h ago", ms / 3_600_000); else -> (ms / 86_400_000).let { if (it == 1L) "yesterday" else tr("{1} days ago", it) } }

/** The same Keep watching, list and profiles on every device with the code; SkyStream Dev's among them. */
@Composable
fun SyncPage(nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val sync = store.sync; val on = sync.on
    val scope = rememberCoroutineScope()
    val first = remember { FocusRequester() }
    val edge = if (wide) 28.dp else 20.dp
    var working by remember { mutableStateOf(false) }
    var said by remember { mutableStateOf<String?>(null) }
    var pin by remember { mutableStateOf<String?>(null) }
    val code = remember { TextFieldState() }; val their = remember { TextFieldState() }
    var devices by remember { mutableStateOf<List<SyncDevice>>(emptyList()) }
    val list = rememberLazyListState()
    LaunchedEffect(on) { list.scrollToItem(0); if (store.platform.keys) first.take() }
    LaunchedEffect(on) { pin = null; if (on) said = null }
    LaunchedEffect(on, sync.state.lastAt / 15_000) { if (on) sync.devices().let { if (it.isNotEmpty()) devices = it } }
    LaunchedEffect(pin) { val p = pin ?: return@LaunchedEffect; while (true) { delay(3000); val got = sync.checkPin(p); if (got == true) break; if (got == null) { pin = null; said = tr("The PIN is over. Show a new one"); break } } }
    fun go(f: suspend () -> Unit) { if (!working) scope.launch { working = true; said = null; try { f() } finally { working = false } } }
    fun join() = go { if (code.text.isNotBlank()) said = sync.join(code.text.toString()) }
    fun add() = go { if (their.text.isNotBlank()) { val ok = sync.approve(their.text.toString()); said = if (ok) tr("Added. It syncs in a moment") else tr("That PIN wasn't found, or is over"); if (ok) their.setTextAndPlaceCursorAtEnd("") } }
    val qr = @Composable { what: String, text: @Composable ColumnScope.() -> Unit ->
        Row(Modifier.fillMaxWidth().background(Ink.raised, RoundedCornerShape(18.dp)).padding(18.dp), Arrangement.spacedBy(24.dp), Alignment.CenterVertically) { QrPicture(what, if (wide) 164.dp else 128.dp); Column(Modifier.weight(1f), Arrangement.spacedBy(8.dp), content = text) }
    }
    Box(Modifier.fillMaxSize().ground(), Alignment.TopCenter) { Margins(150.dp, 110.dp) { LazyColumn(Modifier.widthIn(max = 780.dp).fillMaxSize().focusGroup(), list, contentPadding = PaddingValues(edge, 28.dp + barHeight(), edge, 120.dp)) { grouped(10.dp) {
        fun head(name: String) = heading(name)
        item { Column { PageName(tr("Sync"), nav); Txt(tr("Keep watching, your lists, profiles, settings, sign-ins, media servers, extensions and add-ons, the same on all your devices. SkyStream Dev shares Keep watching, My list and profiles."), type.body, Modifier.padding(top = 8.dp), 4) } }
        said?.let { s -> item { Txt(s, type.label.copy(color = Ink.pandan), Modifier.background(Ink.raised, RoundedCornerShape(14.dp)).fillMaxWidth().padding(14.dp), 3) } }
        if (!on) {
            head(tr("First device"))
            item(contentType = SettingRow) { Pick(tr("Start syncing"), false, note = tr("Not syncing anywhere yet? Start here, then add your other devices"), modifier = Modifier.focusRequester(first), value = if (working) tr("One moment") else null, icon = Icons.forward) { go { said = sync.create() } } }
            head(tr("Join your other devices"))
            val p = pin
            if (p != null) item(key = "pin") { qr("$SYNC_SERVER/pair#$p") { Txt(p.take(3) + " " + p.drop(3), type.hero); Txt(tr("On a device that already syncs, open Settings, then Sync, and enter this PIN under Add a device. SkyStream Dev on a phone can scan it."), type.small, maxLines = 5) } }
            // Stays when the PIN is up, and the focus with it.
            item(key = "show", contentType = SettingRow) { Pick(if (p == null) tr("Show a PIN") else tr("Show another PIN"), false, note = if (p == null) tr("Easiest on a television: then enter it on a device that already syncs") else tr("One is good for ten minutes"), icon = Icons.forward) { go { pin = sync.pin(); if (pin == null) said = tr("The server can't be reached") } } }
            item { Row(Modifier.padding(top = 4.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { Field(code, tr("Or the sync code"), Modifier.weight(1f), ImeAction.Done) { join() }; Button(tr("Join"), null, Look.Primary) { join() } } }
        } else {
            val now = store.platform.now()
            item(contentType = SettingRow) { Pick(tr("Sync now"), true, value = if (sync.busy || working) tr("Syncing") else if (sync.error != null) sync.error else if (sync.state.lastAt > 0) ago(now - sync.state.lastAt) else tr("Not yet"), note = tr("By itself every few seconds while the app is open"), modifier = Modifier.focusRequester(first)) { go { sync.run() } } }
            head(tr("Add a device"))
            item { qr("$SYNC_SERVER/join#${prettyCode(sync.state.code.orEmpty())}") { Txt(prettyCode(sync.state.code.orEmpty()), type.row, maxLines = 2); Txt(tr("On the other device, open Settings, then Sync, and scan this or type the code. Keep it to yourself: whoever has it sees what you watch."), type.small, maxLines = 5) } }
            item { Row(Modifier.padding(top = 4.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { Field(their, tr("Or the PIN the other device shows"), Modifier.weight(1f), ImeAction.Done, numeric = true, most = 6) { add() }; Button(tr("Add"), null, Look.Primary) { add() } } }
            head(tr("Devices"))
            items(devices, key = { it.id }, contentType = { SettingRow }) { d -> val mine = d.id == sync.state.device; Pick(d.name, mine, value = if (mine) tr("This device") else ago(now - d.lastSeen)) { if (!mine) nav.sheet = Sheet(d.name, tr("It comes back if it syncs again. To stop it, stop syncing on that device."), listOf(tr("Keep it") to {}, tr("Take it off the list") to { store.scope.launch { sync.forget(d.id); devices = devices - d }; Unit })) } }
            item { Box(Modifier.padding(top = 14.dp)) { Button(tr("Stop syncing on this device")) { nav.sheet = Sheet(tr("Stop syncing here?"), tr("What is here stays, and your other devices go on."), listOf(tr("Go on syncing") to {}, tr("Stop") to { sync.stop() })) } } }
        }
    } } } }
}

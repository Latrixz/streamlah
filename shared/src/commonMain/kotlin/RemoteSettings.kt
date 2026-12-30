package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** Settings, Phone remote: on a TV or computer which phones may control it; on a phone the screens it may. */
@Composable
internal fun RemoteSettings(nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current; val host = store.remoteHost; val r = store.remote
    val edge = if (wide) 28.dp else 20.dp; val list = rememberLazyListState(); val scope = rememberCoroutineScope()
    val first = remember { FocusRequester() }; FirstFocus(first); SeeksFound(nav, list)
    val code = remember { TextFieldState() }; var busy by remember { mutableStateOf(false) }; var said by remember { mutableStateOf<Outcome?>(null) }
    // A phone taken off this sync since goes from the list.
    if (host.can && store.sync.on) LaunchedEffect(Unit) { store.sync.devices().let { d -> if (d.isNotEmpty()) host.stillSynced(d.map { it.id }.toSet()) } }
    /** Renamed in sync, for all its devices; [said] is the name shown where none was given. */
    fun nameDevice(id: String, said: String) { nav.naming = Naming(device = id to if (id in store.prefs.deviceNames) "" else said) }
    if (host.can) DisposableEffect(Unit) { onDispose { host.unpair() } } else DisposableEffect(Unit) { r.look(); onDispose { r.unlook() } }
    fun add() { val d = code.text.filter { it.isDigit() }.toString(); if (d.length != 6) { said = bad(tr("The code has six digits")); return }
        if (!busy) scope.launch { busy = true; said = null; try { val e = r.add(d); said = if (e == null) { code.clearText(); good(tr("Added. Play on is beside Play on a title's page")) } else bad(e) } finally { busy = false } } }
    Box(Modifier.fillMaxSize().ground(), Alignment.TopCenter) { Margins(150.dp, 110.dp) { val middle = centred(780.dp, edge); LazyColumn(Modifier.fillMaxSize().then(middle.modifier).focusGroup().scrollBar(list), list, contentPadding = PaddingValues(middle.side, 28.dp + barHeight(), middle.side, 120.dp)) { grouped(10.dp) {
        item { SettingHead(Part.Remote, nav) }
        if (host.can) {
            val k = host.kept
            item(contentType = SettingRow) { Pick(tr("Allow phones to control this screen"), k.on, value = if (k.on) tr("On") else tr("Off"), note = tr("Those on your sync, and those you add here, at home or away"), modifier = Modifier.focusRequester(first), lead = { SettingIcon(Icons.phone, Hue.blue) }) { host.allow(!k.on) } }
            if (k.on) {
                item(contentType = SettingRow) { Pick(tr("Ask before a phone replaces what is playing"), k.ask, value = if (k.ask) tr("On") else tr("Off"), note = tr("Someone here has to say yes"), lead = { SettingIcon(Icons.people, Hue.violet) }) { host.askFirst(!k.ask) } }
                item(contentType = SettingRow) { Pick(tr("Add the extension a title needs"), k.adds, value = if (k.adds) tr("On") else tr("Off"), note = tr("Where it isn't here, it is installed from the list the phone has it from, and the title plays. Never for private titles"), lead = { SettingIcon(Icons.down, Hue.teal) }) { host.addMissing(!k.adds) } }
                heading(tr("Add a phone"))
                val o = host.offer
                if (o == null) item { Column(Modifier.fillMaxWidth().foundHere(tr("Add a phone")), Arrangement.spacedBy(10.dp)) { Txt(tr("A phone on your sync needs no code: it finds this screen by itself."), type.body, maxLines = 3); Button(tr("Show a code"), Icons.qr, Look.Primary) { host.pair() } } }
                else item { Row(Modifier.fillMaxWidth().background(Ink.raised, RoundedCornerShape(20.dp)).padding(20.dp), Arrangement.spacedBy(22.dp), Alignment.CenterVertically) {
                    QrPicture(remoteLink(o.first, o.second), if (wide) 168.dp else 124.dp)
                    Column(Modifier.weight(1f), Arrangement.spacedBy(8.dp)) {
                        Txt(o.first.take(3) + " " + o.first.drop(3), type.hero)
                        Txt(tr("Scan it with the phone's camera. Or on the phone open Settings, then Phone remote, and type the code. It works for five minutes."), type.body, maxLines = 6)
                        val done = remember { FocusRequester() }; if (store.platform.keys) LaunchedEffect(Unit) { done.take() }
                        Button(tr("Done"), null, Look.Plain, Modifier.focusRequester(done)) { host.unpair() }
                    }
                } }
                val phones = host.list
                if (phones.isNotEmpty()) heading(tr("Phones"))
                for (p in phones) item(key = "phone ${p.id}", contentType = SettingRow) { val name = host.nameOf(p).ifEmpty { tr("a phone") }; val how = if (p.key.isEmpty()) tr("On your sync") else tr("Added with a code")
                    Pick(name, false, note = how, lead = { SettingIcon(Icons.phone, Hue.slate) }) { nav.sheet = menuOf(name, how, listOf(
                        Doing(tr("Rename"), Icons.edit) { val id = host.syncIdOf(p); if (id != null) nameDevice(id, p.name) else nav.naming = Naming(phone = p.id) },
                        Doing(tr("Remove"), Icons.bin, danger = true) { nav.sheet = Sheet(tr("Remove {1}?", name), tr("It won't control this screen any more."), listOf(tr("Keep it") to {}, tr("Remove") to { host.remove(p) })) }), art = signArt(Icons.phone, Hue.slate)) } }
                if (k.away.isNotEmpty() && store.sync.on) item { Button(tr("Let removed phones in again")) { host.letBack() } }
            }
        } else {
            // What a TV or computer gives this phone to go on with.
            item(contentType = SettingRow) { Pick(tr("Take what plays on a screen"), host.kept.on, value = if (host.kept.on) tr("On") else tr("Off"), note = tr("While Streamlah is open here, a TV or computer can send what it plays. This phone asks first"), modifier = Modifier.focusRequester(first), lead = { SettingIcon(Icons.phone, Hue.blue) }) { host.allow(!host.kept.on) } }
            item(contentType = SettingRow) { Pick(tr("Add the extension a title needs"), host.kept.adds, value = if (host.kept.adds) tr("On") else tr("Off"), note = tr("Where it isn't here, it is installed from the list the screen has it from. Never for private titles"), lead = { SettingIcon(Icons.down, Hue.teal) }) { host.addMissing(!host.kept.adds) } }
            val rows = r.rows
            if (r.live.isEmpty()) item { StatusCard(tr("No screen is open now"), tr("Open Streamlah on a TV or computer, and choose it beside Play."), Health.Off, Modifier.padding(bottom = 6.dp)) }
            if (rows.isNotEmpty()) heading(tr("Your screens"))
            // One that is open is pressed for its remote, at once; one is renamed or taken away by the key at its end.
            for (x in rows) item(key = "screen ${x.added?.room ?: x.key}", contentType = SettingRow) {
                val how = if (x.added == null) tr("On your sync") else tr("Added with a code"); val sign = if (x.tv) Icons.tv else Icons.laptop
                val menu = { nav.sheet = menuOf(x.name, how, listOf(
                    Doing(tr("Rename"), Icons.edit) { val l = x.live?.takeIf { r.mine(it.key) }; if (l != null) nameDevice(l.key.substringAfter('/'), l.said) else x.added?.let { nav.naming = Naming(screen = it.room) } },
                    Doing(tr("Remove"), Icons.bin, danger = true) { nav.sheet = Sheet(tr("Remove {1}?", x.name), tr("This phone won't control it any more, and goes from its list. To use it again, show a code on it and add it here."), listOf(tr("Keep it") to {}, tr("Remove") to { r.remove(x) })) }), art = signArt(sign, Hue.blue)) }
                Pick(x.name, false, value = if (x.live != null) tr("Ready") else null, note = how, lead = { SettingIcon(sign, Hue.blue) },
                    trail = { if (x.live != null) Txt(tr("Ready"), type.small, maxLines = 1); RoundKey(Icons.dots, tr("More for {1}", x.name), flat = true, onClick = menu) }) {
                    val l = x.live; if (l != null) { r.take(l.key); nav.remote = RemoteView.Page } else menu() } }
            heading(tr("Add a TV or computer"))
            item { Column(Modifier.fillMaxWidth().background(Ink.raised, RoundedCornerShape(20.dp)).padding(16.dp), Arrangement.spacedBy(12.dp)) {
                Txt(tr("On it, open Settings, then Phone remote, and show a code. One on your sync needs none."), type.body, maxLines = 4)
                Field(code, tr("Type a code"), Modifier.fillMaxWidth(), ImeAction.Done, numeric = true, most = 6, ground = Ink.base) { add() }
                Button(if (busy) tr("Waiting for it to answer") else tr("Add"), Icons.plus, Look.Primary, Modifier.fillMaxWidth(), !busy) { add() }
                said?.let { Said(it) }
            } }
            val feel = store.prefs.orders.remote; fun set(f: (RemoteFeel) -> RemoteFeel) = store.setPrefs { it.copy(orders = it.orders.copy(remote = f(it.orders.remote))) }
            heading(tr("Keys of the remote"))
            item(contentType = SettingRow) { Pick(tr("Buzz as a key is pressed"), false, value = feel.buzz.label, turns = false, lead = { SettingIcon(Icons.pulse, Hue.pink) }) { nav.sheet = Sheet(tr("Buzz as a key is pressed"), null, Buzz.entries.map { b -> b.label to { set { it.copy(buzz = b) } } }, feel.buzz.ordinal) } }
            item(contentType = SettingRow) { Pick(tr("Click as a key is pressed"), feel.click, value = if (feel.click) tr("On") else tr("Off"), lead = { SettingIcon(Icons.sound, Hue.violet) }) { set { it.copy(click = !it.click) } } }
            if (store.platform.volumeKeys) item(contentType = SettingRow) { Pick(tr("Volume keys set the screen's volume"), feel.volumeKeys, value = if (feel.volumeKeys) tr("On") else tr("Off"), note = tr("While the remote is open on this phone"), lead = { SettingIcon(Icons.options, Hue.amber) }) { set { it.copy(volumeKeys = !it.volumeKeys) } } }
        }
    } } } }
}

package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/** A box that is ticked or not: what a line of a shared set says of itself. */
@Composable
private fun PackTick(on: Boolean) {
    val shape = RoundedCornerShape(7.dp)
    Box(Modifier.size(22.dp).then(if (on) Modifier.background(Ink.pandan, shape) else Modifier.border(1.5.dp, Ink.mute, shape)), Alignment.Center) {
        if (on) Icon(Icons.check, 14.dp, Color(0xFF0B0C0F))
    }
}

/** The end of a line of a shared set: its tick; or that it is here already, or that this device can't run it. */
@Composable
private fun PackEnd(on: Boolean, here: Boolean, runs: Boolean = true) = if (!runs) ValuePill(tr("Not on this device"), false) else if (here) ValuePill(tr("Added"), true) else PackTick(on)

/**
 * A shared set's lines, to choose from ([chosen] read as each is pressed, not as it was drawn): each list with its extensions under it, then add-ons, Nuvio lists, music sources and
 * playlists. [has]: here already, said and not to be chosen; [opens]: whether this device runs a list's kind.
 */
private fun LazyListScope.packLines(p: Pack, chosen: () -> Set<String>, has: Set<String>, first: FocusRequester?, opens: (Kind) -> Boolean, set: (Set<String>) -> Unit) {
    var firstGiven = false
    fun Modifier.firstOne() = if (first != null && !firstGiven) { firstGiven = true; focusRequester(first) } else this
    fun group(head: String, items: List<PackItem>, key: (String) -> String, childKey: ((String, String) -> String)?, kindOf: (PackItem) -> Kind?) {
        if (items.isEmpty()) return
        heading(head)
        for (l in items) {
            val kind = kindOf(l); val runs = kind == null || opens(kind)
            val k = key(l.url); val here = k in has
            val children = childKey?.let { c -> l.plugins.map { c(l.url, it.id) } }.orEmpty()
            val warn = mayHoldKeys(l.url)
            val note = listOfNotNull(kind?.label, if (l.plugins.isNotEmpty()) counted(l.plugins.size, "extension") else null, if (warn) tr("Its address may hold your own settings or keys") else host(l.url)).joinToString("  ·  ")
            val m = if (runs) Modifier.firstOne() else Modifier
            item(key = k, contentType = SettingRow) {
                Pick(l.name.ifBlank { host(l.url) }, false, note = note, modifier = m, noteLines = 2, trail = { PackEnd(k in chosen(), here, runs) }) {
                    if (!runs || here && children.all { it in has }) return@Pick
                    val now = chosen(); set(if (k in now && !here) now - k - children.toSet() else now + k + children.filter { it !in has })
                }
            }
            if (childKey != null && runs) for (x in l.plugins) { val c = childKey(l.url, x.id); val got = c in has
                item(key = c, contentType = SettingRow) {
                    Pick(x.name.ifBlank { x.id }, false, lead = { Spacer(Modifier.width(14.dp)) }, trail = { PackEnd(c in chosen(), got) }) {
                        if (got) return@Pick
                        val now = chosen(); set(if (c in now) now - c else now + c + k)
                    }
                }
            }
            // Each list a group of its own.
            item(key = "$k gap") { Spacer(Modifier.height(2.dp)) }
        }
    }
    group(tr("Lists and extensions"), p.lists, ::packListKey, ::packExtensionKey) { l -> Kind.entries.firstOrNull { it.name == l.kind } ?: Kind.CloudStream }
    group(tr("Stremio add-ons"), p.addons, ::packAddonKey, null) { null }
    group(tr("Nuvio lists"), p.nuvio, ::packNuvioKey, null) { null }
    group(tr("Music sources"), p.music, ::packMusicKey, ::packMusicSourceKey) { null }
    group(tr("Live TV playlists"), p.live, ::packLiveKey, null) { null }
}

private fun host(u: String) = u.substringAfter("://").substringBefore('/').removePrefix("www.")

/** Settings, Share extensions: what of the profile's lists, extensions, add-ons and playlists to share, and one link for it ([Pack]); and a shared set's code, to open. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SharePackPage(nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val edge = if (wide) 28.dp else 20.dp
    val scope = rememberCoroutineScope()
    val all = remember(store.saved.repos, store.saved.installed, store.saved.addons, store.saved.nuvio, store.saved.musicLists, store.saved.musicPlugins, store.saved.playlists) { store.saved.pack(store::installedOf) }
    var chosen by remember(all) { mutableStateOf(all.shareFirst()) }
    val name = remember { TextFieldState() }; val code = remember { TextFieldState() }
    var made by remember { mutableStateOf<Pair<String, Pack>?>(null) }
    var working by remember { mutableStateOf(false) }
    var said by remember { mutableStateOf<Outcome?>(null) }
    val first = remember { FocusRequester() }
    val list = rememberLazyListState()
    SeeksFound(nav, list)
    FirstFocus(first)
    fun open() { val c = packCode(code.text.toString()); if (c == null) said = bad(tr("That isn't the code of a shared set")) else { said = null; nav.push(Screen.TakePack(c)) } }
    val shared = all.chosen(chosen).copy(name = name.text.toString().trim())
    Box(Modifier.fillMaxSize().ground(), Alignment.TopCenter) { Margins(150.dp, 110.dp) { val middle = centred(780.dp, edge); LazyColumn(Modifier.fillMaxSize().then(middle.modifier).focusGroup().scrollBar(list), list, contentPadding = PaddingValues(middle.side, 28.dp + barHeight(), middle.side, 120.dp)) { grouped(10.dp) {
        item { SettingHead(Part.Share, nav, tr("Choose what to share. One link installs it on another device, or for a friend: your lists of every kind, the extensions from them, add-ons and playlists.")) }
        val m = made
        if (m != null) {
            // The code, its picture, and the link to copy, in one card.
            item(key = "made") { Column(Modifier.fillMaxWidth().background(Ink.raised, RoundedCornerShape(18.dp)).padding(14.dp), Arrangement.spacedBy(12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    QrPicture(Packs.link(m.first), 112.dp)
                    Column(Modifier.weight(1f)) {
                        Txt(prettyParty(m.first), type.title.copy(color = Ink.ivory, letterSpacing = 2.sp))
                        Txt(m.second.says, type.small, Modifier.padding(top = 2.dp), 2)
                        Txt(tr("Others open the link, or enter this code in StreamLah under Settings, Share extensions."), type.small.copy(color = Ink.mute), Modifier.padding(top = 4.dp), 5)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(tr("Copy link"), Icons.copy, Look.Primary, Modifier.focusRequester(first)) { said = if (store.platform.copy(Packs.message(m.second, m.first))) good(tr("Link copied. Send it to a friend: it opens StreamLah on this set")) else bad(tr("This device can't copy. Show the picture or the code instead")) }
                    Button(tr("Change what is shared")) { made = null; said = null }
                }
            } }
            said?.let { s -> item { Said(s) } }
        }
        if (all.empty) item { StatusCard(tr("Nothing to share yet"), tr("Add lists of extensions under Installed first"), Health.Off, Modifier.padding(top = 4.dp)) }
        else if (m == null) {
            item(key = "name") { Field(name, tr("Name of the set (optional)"), Modifier.fillMaxWidth().padding(top = 4.dp), ImeAction.Done) {} }
            // Its buttons wrap onto a second line where they don't fit (a phone, a long language); what is chosen beside them.
            item(key = "make") { FlowRow(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(if (working) tr("One moment") else tr("Make a link"), Icons.link, Look.Primary, enabled = !shared.empty) {
                    if (working) return@Button
                    scope.launch { working = true; said = null; try { val (c, why) = Packs.make(store.platform, shared); if (c != null) made = c to shared else said = bad(why ?: tr("The link couldn't be made. Try again")) } finally { working = false } }
                }
                Button(tr("Choose all")) { chosen = all.keys }
                Button(tr("Choose none")) { chosen = emptySet() }
            } }
            if (!shared.empty) item(key = "says") { Txt(shared.says, type.small, Modifier.padding(start = 16.dp, top = 8.dp)) }
            said?.let { s -> item { Said(s, Modifier.padding(top = 8.dp)) } }
            aside(tr("The link holds only the addresses and names chosen here, kept on StreamLah's server for anyone with the code: never sign-ins, keys or an extension's settings. Addresses that may hold your own keys are left out unless you choose them."), top = 10.dp)
            packLines(all, { chosen }, emptySet(), first, { true }) { chosen = it }
        }
        heading(tr("Open a shared set"))
        item(key = "open") { Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Field(code, tr("Code or link"), Modifier.weight(1f).then(if (all.empty && m == null) Modifier.focusRequester(first) else Modifier), ImeAction.Go) { open() }
            Button(tr("Open")) { open() }
        } }
    } } } }
}

/** A shared set opened by its link or code: everything ticked but what is here already, then Install. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TakePackPage(s: Screen.TakePack, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val edge = if (wide) 28.dp else 20.dp
    val first = remember { FocusRequester() }
    val list = rememberLazyListState()
    var tries by remember { mutableIntStateOf(0) }
    LaunchedEffect(s.code, tries) {
        if (s.pack != null) return@LaunchedEffect
        s.failed = null
        val (p, why) = Packs.read(store.platform, s.code)
        if (p == null) s.failed = why else s.pack = p
    }
    val p = s.pack
    val has = remember(p, store.saved.repos, store.saved.installed, store.saved.addons, store.saved.nuvio, store.saved.musicLists, store.saved.musicPlugins, store.saved.playlists) { p?.let { store.packHas(it) }.orEmpty() }
    fun opens(l: PackItem) = store.opensHere(Kind.entries.firstOrNull { it.name == l.kind } ?: Kind.CloudStream)
    // Everything at first, but what is here and what this device can't run.
    if (p != null && s.chosen == null) s.chosen = p.keys - has - p.lists.filter { !opens(it) }.flatMap { l -> listOf(packListKey(l.url)) + l.plugins.map { packExtensionKey(l.url, it.id) } }.toSet()
    val chosen = s.chosen.orEmpty()
    val working = store.busy["pack"] == true
    val todo = p?.chosen(chosen - has)
    FirstFocus(first, p != null, s.failed)
    Box(Modifier.fillMaxSize().ground(), Alignment.TopCenter) { Margins(150.dp, 110.dp) { val middle = centred(780.dp, edge); LazyColumn(Modifier.fillMaxSize().then(middle.modifier).focusGroup().scrollBar(list), list, contentPadding = PaddingValues(middle.side, 28.dp + barHeight(), middle.side, 120.dp)) { grouped(10.dp) {
        item { PageHead(p?.name?.ifBlank { null } ?: tr("Shared extensions"), nav, p?.says ?: tr("Code of the set: {1}", prettyParty(s.code))) }
        val why = s.failed
        if (p == null) {
            if (why == null) item { Row(Modifier.padding(top = 8.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) { Busy(); Txt(tr("One moment"), type.small) } }
            else {
                item { Said(why, false, Modifier.padding(top = 6.dp)) }
                item { Row(Modifier.padding(top = 10.dp)) { Button(tr("Try again"), null, Look.Primary, Modifier.focusRequester(first)) { tries++ } } }
            }
            return@grouped
        }
        s.done?.let { d -> item { Said(d, true, Modifier.padding(top = 6.dp)) } }
        item(key = "go") { FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val n = todo?.let { it.listCount + it.extensionCount } ?: 0
            Button(if (working) store.doing ?: tr("One moment") else if (n == 0 && s.done != null) tr("Done") else tr("Install {1}", todo?.says.orEmpty()).trim(), if (working) null else Icons.download, Look.Primary, Modifier.focusRequester(first), enabled = working || n > 0 || s.done != null) {
                if (working) return@Button
                if (n == 0) { nav.pop(); return@Button }
                val t = todo ?: return@Button
                store.scope.launch { store.busy["pack"] = true; try { s.done = store.takePack(t) } finally { store.busy.remove("pack") } }
            }
            if (!working) Button(tr("Choose none")) { s.chosen = emptySet() }
        } }
        aside(tr("Extensions are code made by others, and what they show is theirs. Install only what you trust."), top = 10.dp)
        packLines(p, { s.chosen.orEmpty() }, has, null, store::opensHere) { s.chosen = it }
    } } } }
}

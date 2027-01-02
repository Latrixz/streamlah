package com.streamlah

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/** Settings › Player › Your mpv files: the switch for this device, the files, and what mpv said of them. A file opened is written in place of the list. */
@Composable
fun MpvFilesPage(nav: Nav) {
    val store = LocalStore.current; val wide = LocalWide.current; val own = store.ownMpv; val files = own.files
    var open by remember { mutableStateOf<String?>(null) }
    val first = remember { FocusRequester() }; val back = remember { FocusRequester() }; var was by remember { mutableStateOf<String?>(null) }
    val edge = if (wide) 28.dp else 20.dp
    val said by produceState(emptyList<String>(), files, own.on) { value = own.said() }
    val conf = remember(files) { ownConf(files["mpv.conf"].orEmpty(), files.keys) }
    val barred = rememberLazyListState()
    LaunchedEffect(Unit) { own.load() }
    fun shut() { was = open; open = null }
    open?.let { path -> MpvFileEditor(nav, path, ::shut); return }
    if (was == null) FirstFocus(first) else LaunchedEffect(Unit) { if (!back.take()) first.take() }
    fun mark(path: String) = if (path == was) Modifier.focusRequester(back) else Modifier
    Box(Modifier.fillMaxSize().ground(), Alignment.TopCenter) {
        Margins(150.dp, 70.dp) { val middle = centred(780.dp, edge); SeeksFound(nav, barred); LazyColumn(Modifier.fillMaxSize().then(middle.modifier).focusGroup().scrollBar(barred), barred, contentPadding = PaddingValues(middle.side, 28.dp + barHeight(), middle.side, 120.dp)) { grouped(10.dp) {
            item { SettingHead(Part.MpvFiles, nav, Part.MpvFiles.about, Modifier.padding(bottom = 6.dp)) }
            item("use", SettingRow) { Pick(tr("Use them on this device"), own.on, value = if (own.on) tr("On") else tr("Off"), note = tr("From the next video"), modifier = Modifier.focusRequester(first), lead = { SettingIcon(Icons.play, Hue.violet) }) { store.scope.launch { own.use(!own.on) } } }
            if (store.platform.secondPlayer != null) aside(tr("They work in videos mpv plays: choose mpv in Player, under Built-in player."))
            aside(tr("Scripts can do whatever Streamlah can on this device. Add only ones you trust."))
            heading(tr("Files"))
            item("add", SettingRow) { Pick(tr("Add files"), false, note = tr("mpv.conf, input.conf, scripts (.lua) and their .conf, shaders (.glsl, .hook)"), lead = { SettingIcon(Icons.plus, Hue.green) }) { addMpvFiles(store) } }
            for (path in listOf("mpv.conf", "input.conf")) item(path, SettingRow) { Pick(path, false, value = if (path in files) tr("Edit") else tr("Empty"), note = if (path == "mpv.conf") tr("How the picture, sound and subtitles are made") else tr("What keys do while a video plays"), modifier = mark(path), lead = { SettingIcon(Icons.paper, Hue.slate) }) { open = path } }
            for (path in files.keys.filter { '/' in it }.sorted()) item(path, SettingRow) {
                Pick(path.substringAfter('/'), false, value = when (path.substringBefore('/')) { "scripts" -> tr("Script"); "shaders" -> tr("Shader"); else -> tr("A script's settings") }, modifier = mark(path), lead = { SettingIcon(if (path.startsWith("shaders/")) Icons.sparkle else Icons.paper, if (path.startsWith("shaders/")) Hue.violet else Hue.teal) }) { open = path }
            }
            aside(if (own.tooBig) tr("More than {1} MB in all, too much for sync: these stay on this device.", MPV_MOST / 1_000_000) else tr("They sync to your other devices, and each uses them only once it is turned on there."))
            if (conf.left.isNotEmpty()) aside(tr("In mpv.conf, Streamlah sets these itself and leaves yours out: {1}", conf.left.joinToString(", ")))
            if (conf.missing.isNotEmpty()) aside(tr("mpv.conf names shaders that aren't here: {1}", conf.missing.joinToString(", ")))
            if (own.on && said.isNotEmpty()) { heading(tr("What mpv said last time")); aside(said.joinToString("\n")) }
        } } }
    }
}

/** Files chosen for mpv, each put in its place. */
private fun addMpvFiles(store: Store) {
    val picking = store.platform.pickFiles(setOf("conf", "lua", "glsl", "hook")) { all -> store.scope.launch {
        val no = store.ownMpv.bring(all)
        store.notice = if (no.isEmpty()) tr("Added. From the next video") else tr("mpv takes no such file here: {1}", no.joinToString(", "))
    } }
    if (!picking) store.notice = tr("This device has nothing to choose a file with")
}

/** One file's words, to read and change; taken away from here too. Saved empty, it is taken away. */
@Composable
private fun MpvFileEditor(nav: Nav, path: String, shut: () -> Unit) {
    val store = LocalStore.current; val type = LocalType.current; val own = store.ownMpv; val wide = LocalWide.current; val tv = store.platform.isTv
    val was = remember(path) { own.files[path].orEmpty() }
    val text = remember(path) { TextFieldState(was) }
    val first = remember { FocusRequester() }; val focus = LocalFocusManager.current; val keyboard = LocalSoftwareKeyboardController.current
    var on by remember { mutableStateOf(false) }
    val changed = text.text.toString() != was
    fun save() { val now = text.text.toString(); store.scope.launch { own.change { f -> if (now.isBlank()) f - path else f + (path to now) }; store.notice = tr("Saved. From the next video") }; shut() }
    // Left with something written: asked, as it would be gone.
    fun leave() { if (!changed) shut() else nav.sheet = Sheet(tr("Save {1}?", path.substringAfter('/')), null, listOf(tr("Save") to { save() }, tr("Don't save") to shut)) }
    store.platform.BackHandler(nav.sheet == null) { leave() }
    FirstFocus(first)
    Box(Modifier.fillMaxSize().ground(), Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 980.dp).fillMaxSize().padding(start = if (wide) 28.dp else 16.dp, end = if (wide) 28.dp else 16.dp, top = 28.dp + barHeight(), bottom = 24.dp).imePadding(), Arrangement.spacedBy(12.dp)) {
            Txt(path.substringAfter('/'), type.title, maxLines = 1)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(tr("Save"), look = Look.Primary, modifier = Modifier.focusRequester(first)) { save() }
                Button(tr("Close")) { leave() }
                if (path in own.files) Button(tr("Remove"), Icons.bin) { nav.sheet = Sheet(tr("Remove {1}?", path.substringAfter('/')), null, listOf(tr("Keep it") to {}, tr("Remove it") to { store.scope.launch { own.change { it - path } }; shut() })) }
            }
            // Written from the left in every language, as mpv's files are.
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                BasicTextField(text, Modifier.fillMaxWidth().weight(1f).typedIn(remember(text) { Typed(text) }).onFocusChanged { on = it.isFocused }.onPreviewKeyEvent { e ->
                    // A remote's Up on the first line goes to the buttons, and OK brings the keyboard.
                    if (!tv || e.type != KeyEventType.KeyDown) false
                    else if (e.key == Key.DirectionUp && '\n' !in text.text.subSequence(0, text.selection.start)) { focus.moveFocus(FocusDirection.Up); true }
                    else if (e.key == Key.DirectionCenter) { keyboard?.show(); true } else false
                }, textStyle = type.label.copy(fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 19.sp, color = Ink.ivory, textDirection = TextDirection.Ltr),
                    lineLimits = TextFieldLineLimits.MultiLine(), cursorBrush = SolidColor(Ink.pandan),
                    decorator = { inner -> Box(Modifier.fillMaxSize().fieldLook(on, Ink.raised, Color.Transparent, 20.dp).padding(horizontal = 16.dp, vertical = 14.dp)) {
                        if (text.text.isEmpty()) Txt(if (path == "input.conf") "g cycle deband\nCtrl+s screenshot" else if (path == "mpv.conf") "deband=yes\nscale=ewa_lanczossharp" else "", type.label.copy(fontFamily = FontFamily.Monospace, fontSize = 13.sp, color = Ink.mute), maxLines = 4)
                        inner()
                    } })
            }
        }
    }
}

package com.streamlah

import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** How long the source's name is held to open the private space. */
const val SPACE_HOLD_MS = 3000L

/**
 * Held for [ms], by finger, mouse, or a remote's OK: [then], and the press isn't a tap as well. Shorter, it is a tap as ever.
 * Nothing shows meanwhile: a hold that isn't known about looks like nothing.
 */
@Composable
fun Modifier.held(ms: Long = SPACE_HOLD_MS, on: Boolean = true, then: () -> Unit): Modifier {
    if (!on) return this
    // A key's press: its wait while it is down, and whether that ran out, so that its letting go isn't a press.
    val scope = rememberCoroutineScope(); val key = remember { HeldKey() }
    val act by rememberUpdatedState(then)
    return this
    .pointerInput(ms) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            // Lifted, or a scroll begun, before the time: not held. Null only for the time run out. A finger kept down for seconds
            // drifts, which the page took for a scroll and the hold was lost; and what is held may grow smaller under it (the
            // source's name folds away). So only how far it went counts, and once it has rested a moment the page isn't given it.
            val slop = viewConfiguration.touchSlop; val far = maxOf(slop * 3, 40.dp.toPx())
            val ended = withTimeoutOrNull(ms) {
                while (true) {
                    val e = awaitPointerEvent(PointerEventPass.Initial)
                    val c = e.changes.firstOrNull { it.id == down.id }
                    if (c == null || !c.pressed || e.changes.size > 1) break
                    val went = (c.position - down.position).getDistance()
                    if (went > (if (c.uptimeMillis - down.uptimeMillis < viewConfiguration.longPressTimeoutMillis) slop else far)) break
                    if (went > slop * .6f) c.consume()
                }
                true
            }
            if (ended == null) {
                act()
                // What lifts the finger now isn't a tap.
                while (true) { val e = awaitPointerEvent(PointerEventPass.Initial); e.changes.forEach { it.consume() }; if (e.changes.none { it.pressed }) break }
            }
        }
    }
    // The box it opens takes the focus, and the key's letting go with it: begun anew here, or the next hold did nothing.
    .onFocusChanged { if (!it.hasFocus) key.up() }
    .onPreviewKeyEvent { e ->
            if (e.key != Key.DirectionCenter && e.key != Key.Enter && e.key != Key.NumPadEnter) return@onPreviewKeyEvent false
            when (e.type) {
                KeyEventType.KeyDown -> { if (!key.down) { key.down = true; key.wait = scope.launch { delay(ms); key.done = true; act() } }; key.done }
                KeyEventType.KeyUp -> { val was = key.done; key.up(); was }
                else -> false
            }
        }
}
private class HeldKey { var down = false; var done = false; var wait: Job? = null; fun up() { wait?.cancel(); wait = null; down = false; done = false } }

/**
 * The private space's box: one password, or this device's PIN for it (Use PIN, offered to everyone alike, so the box never says
 * whether there is one). It opens the space it is the password of; one that opens none asks for it again,
 * and, typed the same, makes a new space. It looks and asks the same whether the profile has a space or not.
 * [changing]: a new password for the space that is open.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SpaceBox(changing: Boolean, onClose: () -> Unit) {
    val store = LocalStore.current; val type = LocalType.current
    val pass = remember { TextFieldState() }; val again = remember { TextFieldState() }
    var twice by remember { mutableStateOf(changing) }
    var said by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var pin by remember { mutableStateOf(false) }
    val first = remember { FocusRequester() }; val second = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    // Back from the PIN pad too.
    LaunchedEffect(pin) { if (!pin) first.take() }
    LaunchedEffect(twice) { if (twice && !changing) second.take() }
    // A phone's strong finger or face, offered to everyone alike as Use PIN is, never asked by itself: a miss says the same whether a space opens so here or not.
    val bio = if (changing) null else store.biometric?.strong
    val byBio: suspend () -> Unit = { if (store.openSpaceByBiometric()) onClose() else { pin = false; said = tr("Nothing opened that way. Type its password") } }
    fun askBio() { if (busy) return; busy = true; said = null; scope.launch { try { byBio() } finally { busy = false } } }
    fun go() {
        if (busy) return
        val p = pass.text.toString()
        if (p.isEmpty()) return
        if (twice && p.length < SPACE_SHORTEST) { said = tr("At least {1} letters or digits", SPACE_SHORTEST); return }
        if (twice && again.text.toString() != p) { said = tr("The two aren't the same"); again.clearText(); return }
        busy = true; said = null
        scope.launch {
            try {
                if (changing) { val hadPin = store.space?.file?.id in store.spacePinIds; store.respace(p); store.notice = if (hadPin) tr("Password changed. Set its PIN again") else tr("Password changed"); onClose(); return@launch }
                if (store.openSpace(p, again = twice)) { onClose(); return@launch }
                // Opened nothing: asked again, as it would be either way.
                if (!twice) twice = true else { pass.clearText(); again.clearText(); twice = false }
            } finally { busy = false }
        }
    }
    if (pin) {
        PinPad(tr("Private space"), null, { false }, {}, onClose, lead = { SettingIcon(Icons.lock, Hue.violet, 60.dp) }, opens = { typed ->
            when (store.openSpaceByPin(typed)) {
                PinOpened.Opened -> { onClose(); store.spacePinOpened(); null }
                PinOpened.Wrong -> tr("Wrong PIN. Try again.")
                PinOpened.Forgotten -> { pin = false; said = tr("Too many wrong PINs. Type its password"); null }
                PinOpened.Changed -> { pin = false; said = tr("Its password was changed. Type the new one"); null }
            }
        }, under = { Button(tr("Use password"), Icons.key, Look.Quiet) { pin = false } }, bio = bio, byBio = byBio)
        return
    }
    store.platform.BackHandler(true) { onClose() }
    Box(Modifier.fillMaxSize().dimsPage().clickable(null, null) { onClose() }.focusProperties { canFocus = false })
    Box(Modifier.fillMaxSize().imePadding(), Alignment.Center) {
        Column(
            Modifier.width(320.dp).panelled(RoundedCornerShape(26.dp)).clickable(null, null) {}.focusProperties { canFocus = false }.padding(24.dp).keepsFocus(),
            Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally,
        ) {
            SettingIcon(Icons.lock, Hue.violet, 60.dp)
            Txt(if (changing) tr("New password") else tr("Private space"), type.row.copy(textAlign = TextAlign.Center), maxLines = 2)
            // The same for everyone, with a space or without: it says how to make one without saying whether there is one.
            if (!changing && !twice) Txt(tr("Type its password, or choose one to make it"), type.small.copy(textAlign = TextAlign.Center), maxLines = 3)
            Field(pass, tr("Password"), Modifier.fillMaxWidth().focusRequester(first), if (twice) ImeAction.Next else ImeAction.Done, hidden = true, secret = true, ground = Ink.line) { if (twice) runCatching { second.requestFocus() } else go() }
            if (twice) Field(again, tr("Type it again"), Modifier.fillMaxWidth().focusRequester(second), ImeAction.Done, hidden = true, secret = true, ground = Ink.line) { go() }
            if (twice && !changing) Txt(tr("Typed twice, a password that opens nothing makes a new private space."), type.small.copy(textAlign = TextAlign.Center), maxLines = 3)
            // Said to everyone alike: what the password is to the space, not whether there is one.
            if (!changing && !twice && said == null) Txt(tr("Sealed with its password: a forgotten one can't be got back"), type.small.copy(color = Ink.mute, textAlign = TextAlign.Center), maxLines = 3)
            else Txt(said ?: " ", type.small.copy(color = Ink.chili, textAlign = TextAlign.Center), maxLines = 2)
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
                Button(tr("Cancel"), modifier = Modifier.weight(1f)) { onClose() }
                // Said while it opens: it may wait for sync's turn to end, and looked as though nothing had happened.
                Button(if (changing) tr("OK") else if (busy) tr("Opening") else tr("Open"), null, Look.Primary, Modifier.weight(1f), enabled = !busy) { go() }
            }
            // To everyone, with a space and a PIN here or without.
            if (!changing && !twice) FlowRow(Modifier, Arrangement.spacedBy(2.dp, Alignment.CenterHorizontally)) {
                Button(tr("Use PIN"), Icons.grid, Look.Quiet) { said = null; pin = true }
                if (bio != null) Button(bio.use, bio.icon, Look.Quiet) { askBio() }
            }
        }
    }
}

/** On Home while a private space is open: the way to lock it, and to its settings. Only its owner ever sees it. */
@Composable
fun SpaceButton(nav: Nav, modifier: Modifier) {
    val store = LocalStore.current
    if (store.space == null) return
    // A tap locks it at once; held, what else it offers.
    Box(modifier.pressable(19.dp, onLong = {
        nav.sheet = menuOf(tr("Private space"), null, listOf(
            Doing(tr("Lock it now"), Icons.lock) { leaveSpace(store, nav) },
            Doing(tr("Its settings"), Icons.settings) { nav.push(Screen.Setting(Part.Space)) },
        ), main = true, art = signArt(Icons.lock))
    }) { leaveSpace(store, nav) }.semantics { contentDescription = tr("Lock the private space") }, Alignment.Center) { Icon(Icons.lock, 18.dp, Ink.pandan) }
}

/**
 * Out of the private space at once: every page of it closed first (a video's place is kept in the space, not outside it),
 * then it is locked, and Home is the profile's own.
 */
fun leaveSpace(store: Store, nav: Nav) {
    if (store.space == null) return
    nav.spaceShut(); nav.tab = Tab.Home
    store.scope.launch { kotlinx.coroutines.delay(400); store.lockSpace(); nav.homeTop++ }
}

/** The keys that lock it from anywhere, as this computer writes them. */
fun spaceKeys(p: Platform) = if (p.deviceName.startsWith("Mac")) "⌘L" else "Ctrl+L"

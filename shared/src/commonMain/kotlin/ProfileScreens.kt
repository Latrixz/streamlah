package com.streamlah

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.keyframes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import com.streamlah.res.Res
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val pictureBytes = HashMap<Int, ByteArray>()

/** A profile's picture: its own where it has one, in the frame it wears. [moving]: its frame moves (one's own on Home and its page, or the one speaking); [own]: it is the person's own, which moves with light graphics too. */
@Composable
fun Avatar(p: Profile, size: Dp, locked: Boolean = false, moving: Boolean = false, own: Boolean = false, grand: Boolean = false, plain: Boolean = false) {
    val look = if (plain) null else LocalStore.current.saved.looks[p.id]
    Avatar(p.avatar, size, locked, p.photo, look?.shownFrame, look?.shownPicture, moving, own, grand)
}

/** A television's corner shows the profile's own picture without its frame, as before frames came: drawn on every frame of
 * a screen a TV repaints whole, a frame was much of what each press cost there. Its frame is on its page. */
val Store.plainCorner get() = platform.isTv

/** A profile's picture, with rounded corners: [photo], the person's own, in place of the one numbered [n].
 * In a [frame], or as a moving [picture], it is round and a little smaller, so the frame's ring fits in [size]. */
@Composable
fun Avatar(n: Int, size: Dp, locked: Boolean = false, photo: String? = null, frame: String? = null, picture: String? = null, moving: Boolean = false, own: Boolean = false, grand: Boolean = false, simple: Boolean = false) {
    if (simple) {
        // A row of many faces: each the same circle, a frame only a ring of its colour around it, so none reaches over a name or a neighbour.
        val still = !moving || LocalStore.current.facesStill || when (LocalStore.current.motion) { Motion.Full -> false; Motion.None -> !own; Motion.Light -> true }
        val ring = frameTint(frame)
        val d = size - size * .1f
        Box(Modifier.size(size).then(if (ring != null) Modifier.border(size * .035f, ring, CircleShape) else Modifier), Alignment.Center) {
            FramedFace(null, picture, d, !still) { Avatar(n, d, false, photo) }
        }
        return
    }
    if (frame != null || picture != null) {
        // Light graphics keeps others' frames still, but not one's own (one or two at a time); a television's stay still unless Full.
        val still = !moving || LocalStore.current.facesStill || when (LocalStore.current.motion) { Motion.Full -> false; Motion.None -> !own; Motion.Light -> true }
        Box(Modifier.size(size), Alignment.Center) {
            val d = if (frame != null) size / 1.18f else size
            FramedFace(frame, picture, d, !still, grand = grand) { Avatar(n, d, false, photo) }
            if (locked) Box(Modifier.align(Alignment.BottomEnd).background(Color(0xCC000000), CircleShape).padding(size * .05f)) { Icon(Icons.lock, size * .16f, Color.White) }
        }
        return
    }
    Box(Modifier.size(size)) {
        val shape = RoundedCornerShape(size * .18f)
        if (photo != null) PhotoFace(photo, size, shape, Modifier.fillMaxSize().clip(shape)) else {
            val bytes by produceState(pictureBytes[n], n) { value = pictureBytes.getOrPut(n) { Res.readBytes(pictureFile(n)) } }
            val px = with(LocalDensity.current) { size.roundToPx() }
            val context = LocalPlatformContext.current
            val request = remember(bytes, px) { bytes?.let { ImageRequest.Builder(context).data(it).size(px, px).memoryCacheKey("avatar$n@$px").build() } }
            if (request != null) AsyncImage(request, null, Modifier.fillMaxSize().clip(shape), contentScale = ContentScale.Crop) else Box(Modifier.fillMaxSize().background(Ink.raised, shape))
        }
        if (locked) Box(Modifier.align(Alignment.BottomEnd).padding(size * .05f).background(Color(0xCC000000), CircleShape).padding(size * .05f)) { Icon(Icons.lock, size * .16f, Color.White) }
    }
}

/** A picture to pick: a ring where the remote is, and a check on the one that is set. */
@Composable
private fun PickPicture(n: Int, size: Dp, chosen: Boolean, modifier: Modifier = Modifier, locked: Boolean = false, label: String? = null, over: (@Composable BoxScope.() -> Unit)? = null, onFocus: (() -> Unit)? = null, photo: String? = null, onClick: () -> Unit) {
    val type = LocalType.current
    var on by remember { mutableStateOf(false) }
    Column(Modifier.width(size + 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        // The check lies over the ring.
        Box {
            Box(modifier.onFocusChanged { on = it.isFocused }.pressable(size * .18f, onFocus = onFocus, onClick = onClick)) { Avatar(n, size, locked, photo); over?.invoke(this) }
            if (chosen) Box(Modifier.align(Alignment.TopEnd).offset(6.dp, (-6).dp).background(Ink.pandan, CircleShape).border(2.dp, Ink.base, CircleShape).padding(5.dp)) { Icon(Icons.check, 12.dp, Ink.on) }
        }
        if (label != null) Txt(label, type.label.copy(color = if (on) Ink.ivory else Ink.mute, textAlign = TextAlign.Center), Modifier.padding(top = 12.dp).fillMaxWidth())
    }
}

/** Who's watching? As the app starts ([gate]), it is all there is. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProfilesScreen(nav: Nav, gate: Boolean = false) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    var managing by remember { mutableStateOf(false) }
    var asking by remember { mutableStateOf<Pair<Profile, () -> Unit>?>(null) }
    val first = remember { FocusRequester() }
    val all = store.profiles
    val now = store.profile
    // With nothing to ask, only the PIN of the one in use stands between.
    LaunchedEffect(Unit) { if (gate && store.asked && now.locked) asking = now to { store.enter(now.id) } }
    // As the app starts, its window may not have the focus yet.
    val up = androidx.compose.ui.platform.LocalWindowInfo.current.isWindowFocused
    if (store.platform.keys) LaunchedEffect(asking == null, up) { if (asking == null) { repeat(5) { if (first.take()) return@LaunchedEffect } } }
    fun with(p: Profile, always: Boolean = true, then: () -> Unit) { if (p.locked && always) asking = p to then else then() }
    Box(Modifier.fillMaxSize().ground()) {
        Column(Modifier.fillMaxSize().scrolls().clearOfTop().padding(24.dp), Arrangement.spacedBy(30.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
            Txt(if (managing) tr("Manage profiles") else tr("Who's watching?"), type.hero)
            val size = if (wide) 116.dp else 96.dp
            FlowRow(Modifier.widthIn(max = 760.dp).focusGroup(), Arrangement.spacedBy(18.dp, Alignment.CenterHorizontally), Arrangement.spacedBy(22.dp)) {
                for (p in all) PickPicture(
                    p.avatar, size, p.id == now.id, if (p.id == now.id) Modifier.focusRequester(first) else Modifier, p.locked, p.label,
                    if (managing) ({ Box(Modifier.matchParentSize().background(Color(0x99000000), RoundedCornerShape(size * .18f)), Alignment.Center) { Icon(Icons.edit, 32.dp, Color.White) } }) else null,
                    // The page keeps the colours of the profile in use, whichever is pointed at.
                    null, p.photo,
                ) {
                    if (managing) with(p, p.id != now.id) { nav.push(Screen.EditProfile(p.id)) }
                    else if (!gate && p.id == now.id) nav.pop()
                    else with(p) { if (!gate && Screen.Me in nav.stack) store.afterTurn = Screen.Me; store.enter(p.id) }
                }
                if (!gate && all.size < MOST_PROFILES) {
                    var on by remember { mutableStateOf(false) }
                    Column(Modifier.width(size + 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.onFocusChanged { on = it.isFocused }.pressable(size * .18f) { nav.push(Screen.EditProfile(null)) }.size(size).background(Ink.raised, RoundedCornerShape(size * .18f)), Alignment.Center) { Icon(Icons.plus, 36.dp, Ink.mute) }
                        Txt(tr("Add profile"), type.label.copy(color = if (on) Ink.ivory else Ink.mute, textAlign = TextAlign.Center), Modifier.padding(top = 12.dp).fillMaxWidth())
                    }
                }
            }
            if (!gate) Button(if (managing) tr("Done") else tr("Manage profiles")) { managing = !managing }
        }
        // Opened from a page: the way back to it (a phone has no back of its own); as the app starts, the logo.
        if (!gate && nav.stack.isNotEmpty()) BackKey(nav, Modifier.clearOfTop().padding(start = if (wide) 28.dp else 20.dp, top = 16.dp)) { if (managing) managing = false else nav.pop() }
        else Logo(if (wide) 44.dp else 36.dp, Modifier.clearOfTop().padding(start = if (wide) 28.dp else 12.dp, top = if (wide) 20.dp else 10.dp))
        asking?.let { (p, then) ->
            val cancel = if (gate && store.asked && all.size < 2) null else ({ asking = null; if (gate) store.askAgain() })
            // The phone's finger or face, where it opens this profile here: asked at once, the pad under it.
            val bio = store.biometric?.any?.takeIf { p.id in store.bioHere.profiles }
            val byBio: suspend () -> Unit = { if (store.openProfileByBiometric(p)) { asking = null; then() } }
            if (p.password) PasswordPad(tr("Enter the password for {1}", p.label), p.avatar, { p.opens(it) }, { asking = null; then() }, cancel, photo = p.photo, bio = bio, byBio = byBio, bioAtOnce = true)
            else PinPad(tr("Enter the PIN for {1}", p.label), p.avatar, { p.opens(it) }, { asking = null; then(); store.pinOpened(p) }, cancel, photo = p.photo, bio = bio, byBio = byBio, bioAtOnce = true)
        }
    }
}

/**
 * Four digits, by remote, finger, mouse or keyboard. [opens], where given, takes the four in place of [check]: it may take a
 * while (nothing more is typed meanwhile), and says why they didn't, or null where it saw to it. [lead] in place of an avatar,
 * [under] below the keys.
 */
@Composable
fun PinPad(title: String, avatar: Int?, check: (String) -> Boolean, onDone: (String) -> Unit, onCancel: (() -> Unit)?, photo: String? = null,
    lead: (@Composable () -> Unit)? = null, opens: (suspend (String) -> String?)? = null, under: (@Composable () -> Unit)? = null,
    bio: BioKind? = null, byBio: (suspend () -> Unit)? = null, bioAtOnce: Boolean = false) {
    val store = LocalStore.current; val type = LocalType.current
    var typed by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var tries by remember { mutableIntStateOf(0) }
    val shake = shaking(tries)
    val first = remember { FocusRequester() }
    // Typing goes where the focus is: it is brought in here, and again while the profile pressed to open this still holds it
    // (a click leaves it there), so that a keyboard's digits are the PIN's from the start.
    var holds by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { repeat(40) { if (holds) return@LaunchedEffect; runCatching { first.requestFocus() }; kotlinx.coroutines.delay(50) } }
    fun add(d: Char) {
        if (busy) return
        wrong = null
        if (typed.length < 4) typed += d
        if (typed.length < 4) return
        val pin = typed
        if (opens != null) { busy = true; scope.launch { val said = try { opens(pin) } finally { busy = false }; if (said != null) { wrong = said; typed = ""; tries++ } } }
        else if (check(pin)) onDone(pin) else { wrong = tr("Wrong PIN. Try again."); typed = ""; tries++ }
    }
    fun drop() { if (!busy) typed = typed.dropLast(1) }
    // A phone's finger or face, in the corner ✕ had (as a phone's own lock has it); a TV's and a computer's pad stay as they were.
    val finger = bio != null && byBio != null && !store.platform.isTv
    // While the face or finger is asked, the keys are put away, as a phone's own lock does: someone who sees a pad types on it,
    // and the moment it opens their taps would fall on what opened. A moment after, touches still go nowhere (Idle.deafUntil).
    var looking by remember { mutableStateOf(false) }
    fun askBio() { if (busy || byBio == null) return; busy = true; looking = true; wrong = null; scope.launch { try { byBio() } finally { busy = false; looking = false; Idle.deafUntil = store.platform.now() + BIO_DEAF_MS } } }
    if (finger && bioAtOnce) LaunchedEffect(Unit) { askBio() }
    val keysShown by androidx.compose.animation.core.animateFloatAsState(if (looking) 0f else 1f, androidx.compose.animation.core.tween(if (looking) 90 else 220))
    store.platform.BackHandler(onCancel != null) { onCancel?.invoke() }
    Box(Modifier.fillMaxSize().dimsPage().clickable(null, null) { onCancel?.invoke() }.focusProperties { canFocus = false })
    Box(Modifier.fillMaxSize(), Alignment.Center) {
        Column(
            Modifier.width(300.dp).graphicsLayer { translationX = shake.value * density }.panelled(RoundedCornerShape(26.dp)).clickable(null, null) {}.focusProperties { canFocus = false }.padding(24.dp).onPreviewKeyEvent { e ->
                // By the key pressed: a key's own character isn't always with its press (a computer's keyboard), and the number pad's are keys of their own.
                val c = digitOf(e.key) ?: e.utf16CodePoint.toChar()
                if (e.type != KeyEventType.KeyDown) false
                else if (c in '0'..'9') { add(c); true }
                else if (e.key == Key.Backspace) { drop(); true } else false
            }.focusProperties { canFocus = true }.onFocusChanged { holds = it.hasFocus }.keepsFocus(), Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally,
        ) {
            if (lead != null) lead() else if (avatar != null) Avatar(avatar, 64.dp, photo = photo)
            Txt(title, type.row.copy(textAlign = TextAlign.Center), maxLines = 2)
            Row(Modifier.padding(vertical = 4.dp), Arrangement.spacedBy(16.dp)) { repeat(4) { i -> PinDot(i < typed.length, shake.isRunning) } }
            Txt(wrong ?: " ", type.small.copy(color = Ink.chili, textAlign = TextAlign.Center), maxLines = 2)
            for (line in listOf("123", "456", "789", "x0<")) Row(Modifier.graphicsLayer { alpha = keysShown }, Arrangement.spacedBy(12.dp)) {
                for (c in line) Box(
                    (if (c == '1') Modifier.focusRequester(first) else Modifier).pressable(24.dp) { when (c) { 'x' -> if (finger) askBio() else onCancel?.invoke(); '<' -> drop(); else -> add(c) } }.size(68.dp, 48.dp)
                        .then(if (c == 'x' && finger) Modifier.background(Ink.pandan.copy(alpha = .14f), RoundedCornerShape(24.dp)).border(1.5.dp, Ink.pandan.copy(alpha = .5f), RoundedCornerShape(24.dp)) else Modifier.background(Ink.line, RoundedCornerShape(24.dp))), Alignment.Center,
                ) { when (c) { 'x' -> if (finger) Icon(bio!!.icon, 22.dp, Ink.pandan, androidx.compose.ui.Modifier.semantics { contentDescription = bio.use }) else if (onCancel != null) Icon(Icons.close, 17.dp, Ink.mute); '<' -> Icon(Icons.back, 18.dp, Ink.mute); else -> Txt("$c", type.row) } }
            }
            if (finger && onCancel != null) Box(Modifier.pressable(18.dp) { onCancel() }.padding(horizontal = 14.dp, vertical = 6.dp)) { Txt(tr("Cancel"), type.label.copy(color = Ink.mute)) }
            under?.invoke()
        }
    }
}

/** How long touches go nowhere after a face or finger was asked: taps meant for the pad stop short of what it opened. */
const val BIO_DEAF_MS = 700L

/** Letters and digits, by keyboard; [choosing] shows what is typed and takes no fewer than four. */
@Composable
fun PasswordPad(title: String, avatar: Int?, check: (String) -> Boolean, onDone: (String) -> Unit, onCancel: (() -> Unit)?, choosing: Boolean = false, photo: String? = null,
    bio: BioKind? = null, byBio: (suspend () -> Unit)? = null, bioAtOnce: Boolean = false) {
    val store = LocalStore.current; val type = LocalType.current
    val text = remember { TextFieldState() }
    // As the PIN pad's, a button under it: a password has no corner to give.
    val scope = rememberCoroutineScope(); var busy by remember { mutableStateOf(false) }
    val finger = bio != null && byBio != null && !store.platform.isTv
    // As the PIN pad's: put away while the face or finger is asked, touches going nowhere a moment after.
    var looking by remember { mutableStateOf(false) }
    fun askBio() { if (busy || byBio == null) return; busy = true; looking = true; scope.launch { try { byBio() } finally { busy = false; looking = false; Idle.deafUntil = store.platform.now() + BIO_DEAF_MS } } }
    if (finger && bioAtOnce) LaunchedEffect(Unit) { askBio() }
    val keysShown by androidx.compose.animation.core.animateFloatAsState(if (looking) 0f else 1f, androidx.compose.animation.core.tween(if (looking) 90 else 220))
    var wrong by remember { mutableStateOf<String?>(null) }
    var tries by remember { mutableIntStateOf(0) }
    val shake = shaking(tries)
    val first = remember { FocusRequester() }
    // As the PIN pad's: the field takes the focus from the profile pressed to open this, so typing goes into it.
    var holds by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { repeat(40) { if (holds) return@LaunchedEffect; runCatching { first.requestFocus() }; kotlinx.coroutines.delay(50) } }
    fun go() {
        val t = text.text.toString()
        when {
            choosing && t.trim().length < 4 -> { wrong = tr("At least four letters or digits"); tries++ }
            check(t) -> onDone(t)
            else -> { wrong = tr("Wrong password. Try again."); text.edit { replace(0, length, "") }; tries++ }
        }
    }
    store.platform.BackHandler(onCancel != null) { onCancel?.invoke() }
    Box(Modifier.fillMaxSize().dimsPage().clickable(null, null) { onCancel?.invoke() }.focusProperties { canFocus = false })
    Box(Modifier.fillMaxSize().imePadding(), Alignment.Center) {
        Column(
            Modifier.width(320.dp).graphicsLayer { translationX = shake.value * density }.panelled(RoundedCornerShape(26.dp)).clickable(null, null) {}.focusProperties { canFocus = false }.padding(24.dp).keepsFocus(),
            Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally,
        ) {
            if (avatar != null) Avatar(avatar, 64.dp, photo = photo)
            Txt(title, type.row.copy(textAlign = TextAlign.Center), maxLines = 2)
            Field(text, tr("Password"), Modifier.fillMaxWidth().graphicsLayer { alpha = keysShown }.onFocusChanged { holds = it.hasFocus }.focusRequester(first), ImeAction.Done, hidden = !choosing) { go() }
            Txt(wrong ?: " ", type.small.copy(color = Ink.chili, textAlign = TextAlign.Center), maxLines = 2)
            Row(Modifier.graphicsLayer { alpha = keysShown }, Arrangement.spacedBy(12.dp)) {
                if (onCancel != null) Button(tr("Cancel")) { onCancel() }
                Button(tr("OK"), null, Look.Primary) { if (!looking) go() }
            }
            if (finger) Button(bio!!.use, bio.icon, Look.Quiet) { askBio() }
        }
    }
}

/** One of the PIN's four dots: it pops as a digit fills it and fades back as one is taken away; red while the card shakes. */
@Composable
private fun PinDot(filled: Boolean, wrong: Boolean) {
    val grow by androidx.compose.animation.core.animateFloatAsState(if (filled) 1.25f else 1f, androidx.compose.animation.core.spring(dampingRatio = .35f, stiffness = 900f))
    val colour by androidx.compose.animation.animateColorAsState(if (filled) Ink.pandan else if (wrong) Ink.chili else Ink.line, androidx.compose.animation.core.tween(140))
    Box(Modifier.size(14.dp).graphicsLayer { scaleX = grow; scaleY = grow }.background(colour, CircleShape))
}

/** A card's shake from side to side, in dp, each time [tries] goes up: a wrong PIN or password. Drawn only, so nothing under it moves.
 *  On a phone it is felt too, a firm "no" (Reject), as a phone's own lock does, whether or not taps buzz. */
@Composable
private fun shaking(tries: Int): Animatable<Float, *> {
    val x = remember { Animatable(0f) }
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    LaunchedEffect(tries) {
        if (tries > 0) haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.Reject)
        if (tries > 0) x.animateTo(0f, keyframes { durationMillis = 460; 14f at 50; -12f at 130; 9f at 210; -6f at 290; 3f at 370 })
    }
    return x
}

private fun Room.swatch(dark: Boolean) = resolved(dark)

/** What of a profile is changed in a panel over its page. */
private enum class ProfilePart { Picture, Background, Lock, Extensions }

/**
 * A profile as it will be: its picture, name and colour, its page lit in that colour, then a line each for its languages, background, lock
 * and extensions, as Settings has them (the owner, who chose A of the board add-profile). Null makes a new one. On a television or in a
 * wide window the profile stays at the side, its lines beside it.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EditProfile(id: String?, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val old = remember { store.profiles.firstOrNull { it.id == id } }
    val look = remember { old?.let { store.lookOf(it) } ?: (store.prefs.room to store.prefs.accent) }
    val name = remember { TextFieldState(old?.name.orEmpty()) }
    var avatar by remember { mutableIntStateOf(old?.avatar ?: unusedPicture(store.profiles)) }
    var photo by remember { mutableStateOf(old?.photo) }
    // The photo stays among the pictures while another is tried, until it is taken away.
    var mine by remember { mutableStateOf(old?.photo) }
    val scope = rememberCoroutineScope()
    var room by remember { mutableStateOf(look.first) }
    var accent by remember { mutableStateOf(look.second) }
    var newPin by remember { mutableStateOf<String?>(null) }
    var pinned by remember { mutableStateOf(old?.locked == true) }
    var password by remember { mutableStateOf(old?.password == true) }
    var lockAgain by remember { mutableStateOf(old?.lockAgain ?: 0) }
    var choosing by remember { mutableStateOf(false) }
    var choosingWord by remember { mutableStateOf(false) }
    // A new one shares by itself; one that is, stays as it is until another way is picked.
    var kits by remember { mutableStateOf<Kits?>(if (old == null) Kits.Shared else null) }
    val spoke = remember { store.languagesOfProfile(old?.id) }
    var spoken by remember { mutableStateOf(spoke) }
    var part by remember { mutableStateOf<ProfilePart?>(null) }
    val first = remember { FocusRequester() }
    val lines = rememberLineFocus(nav, first, part != null || choosing || choosingWord)
    // Seen as it will be, at once; left without saving, it goes back.
    LaunchedEffect(room, accent) { nav.peek = room to accent }
    DisposableEffect(Unit) { onDispose { nav.peek = null } }
    val dark = androidx.compose.foundation.isSystemInDarkTheme()
    val edge = if (wide) 40.dp else 20.dp
    fun save() { store.saveProfile(old, name.text.toString().trim().take(24), avatar, room, accent, newPin, pinned, password, kits, photo, lockAgain, spoken.takeIf { it != spoke }); if (old != null && !pinned && old.id in store.bioHere.profiles) store.scope.launch { store.bioProfile(old.id, false) }; nav.pop() }
    fun open(p: ProfilePart) { lines.at(p.name); part = p }
    val face: @Composable (Dp) -> Unit = { size ->
        Box(lines.line(ProfilePart.Picture.name).pressable(size * .18f) { open(ProfilePart.Picture) }.semantics { contentDescription = tr("Profile picture") }) {
            Avatar(avatar, size, photo = photo)
            Box(Modifier.align(Alignment.BottomEnd).offset(6.dp, 6.dp).size(34.dp).background(Ink.base, CircleShape).padding(3.dp).background(Ink.pandan, CircleShape), Alignment.Center) { Icon(Icons.edit, 15.dp, Ink.on) }
        }
    }
    val who: @Composable ColumnScope.() -> Unit = {
        face(if (wide) 148.dp else 112.dp)
        Field(name, tr("Me"), Modifier.padding(top = 18.dp).widthIn(max = 300.dp).fillMaxWidth().focusRequester(first), ImeAction.Done, ground = Ink.raised.copy(alpha = Ink.raised.alpha * .6f), large = true) {}
        Row(Modifier.padding(top = 16.dp).widthIn(max = 326.dp).fillMaxWidth().focusGroup(), Arrangement.SpaceBetween) {
            for (a in Accent.entries) Dot(a == accent, a.label, 30.dp, { Color(if (room.swatch(dark).light) a.deep else a.argb).let { drawBehindHalves(it, it) } }) { accent = a }
        }
    }
    val own = when (kits) { null -> old?.ownExtensions == true; Kits.Shared -> false; else -> true }
    val rows: @Composable ColumnScope.() -> Unit = {
        // Every profile having the same settings, its languages are the device's: not this one's to choose.
        if (store.prefs.profileSettings) {
            GroupName(tr("Languages"), Modifier.padding(bottom = 6.dp))
            LanguageLines(spoken, nav, lines, Modifier.padding(bottom = 18.dp)) { l ->
                // A new one's subtitles go with its app's language until they are chosen.
                spoken = if (old == null && l.app != spoken.app && spoken.subs != null && spoken.subs == (spoken.app ?: store.language).let(::subtitlesFor)) l.copy(subs = subtitlesFor(l.app ?: store.language)) else l
            }
        }
        GroupName(tr("Profile"), Modifier.padding(bottom = 6.dp))
        ChoiceRow(tr("Background"), room.label, Icons.palette, Hue.violet, End.First, lines.line(ProfilePart.Background.name)) { open(ProfilePart.Background) }
        ChoiceRow(tr("Lock"), if (!pinned) tr("None") else if (password) tr("Password") else tr("PIN"), Icons.lock, Hue.red, End.Middle, lines.line(ProfilePart.Lock.name)) { open(ProfilePart.Lock) }
        ChoiceRow(tr("Extensions"), if (own) tr("Its own") else tr("Shared"), Icons.puzzle, Hue.green, End.Last, lines.line(ProfilePart.Extensions.name)) { open(ProfilePart.Extensions) }
        if (old != null && old.id != MAIN) Button(tr("Delete profile"), Icons.bin, Look.Danger, Modifier.align(Alignment.CenterHorizontally).padding(top = 26.dp).then(lines.line("delete")).background(Ink.chili.copy(alpha = if (Ink.light) .1f else .16f), RoundedCornerShape(24.dp))) {
            lines.at("delete")
            nav.sheet = Sheet(tr("Delete {1}?", old.label), tr("Their Keep watching, My list and searches go."), listOf(tr("Keep it") to {}, tr("Delete it") to { nav.pop(); store.removeProfile(old.id); Unit }))
        }
    }
    val title = if (old == null) tr("New profile") else tr("Edit profile")
    Box(Modifier.fillMaxSize().ground().profileGlow(Ink.pandan, if (wide) .2f else .5f, if (wide) .55f else .9f)) {
        // In the middle of the window, but its lines scroll as far as its edge, where their bar is.
        // Clear of a phone's camera at whichever side it is, held sideways.
        val cut = WindowInsets.safeDrawing.asPaddingValues().calculateEndPadding(LocalLayoutDirection.current)
        if (wide) BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Start))) { val side = maxOf(edge, (maxWidth - 960.dp) / 2); val far = maxOf(side, cut + 12.dp); Row(Modifier.fillMaxSize().padding(start = side), Arrangement.spacedBy(48.dp)) {
            Column(Modifier.width(300.dp).fillMaxHeight().verticalScroll(rememberScrollState()).clearOfTop().padding(vertical = 24.dp), Arrangement.Center, Alignment.CenterHorizontally, who)
            Column(Modifier.weight(1f).fillMaxHeight().clearOfTop()) {
                Row(Modifier.fillMaxWidth().padding(start = 8.dp, top = 24.dp, bottom = 14.dp, end = far), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { PageName(title, nav) }
                    Button(tr("Save"), null, Look.Primary) { save() }
                }
                Column(Modifier.weight(1f).fillMaxWidth().scrolls().padding(start = 8.dp, end = far, top = 8.dp, bottom = 40.dp), content = rows)
            }
        } } else Column(Modifier.fillMaxSize().scrolls().clearOfTop().imePadding().padding(start = edge, end = edge, top = 16.dp, bottom = 120.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                BackKey(nav)
                Txt(title, type.row.copy(textAlign = TextAlign.Center), Modifier.weight(1f), 2)
                Button(tr("Save"), null, Look.Primary) { save() }
            }
            Column(Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 24.dp), horizontalAlignment = Alignment.CenterHorizontally, content = who)
            Column(Modifier.fillMaxWidth(), content = rows)
        }
        Slides(part) { p, slide -> key(p) {
            val shut = { if (part == p) part = null }
            val chosen = remember { FocusRequester() }
            if (store.platform.keys) LaunchedEffect(Unit) { chosen.take() }
            LocalStore.current.platform.BackHandler(part == p, shut)
            Drawer(shut, slide, if (p == ProfilePart.Picture) 470.dp else 400.dp, .85f, fit = true, modifier = Modifier.padding(start = 22.dp, end = 22.dp, bottom = 24.dp), arrangement = Arrangement.spacedBy(10.dp)) {
                Txt(when (p) { ProfilePart.Picture -> tr("Profile picture"); ProfilePart.Background -> tr("Background"); ProfilePart.Lock -> tr("Lock"); ProfilePart.Extensions -> tr("Extensions") }, type.title, Modifier.padding(bottom = 2.dp), 2)
                when (p) {
                    ProfilePart.Picture -> {
                        // One of the person's own: a photo that stands still (a GIF's first picture). What moves is earned in Frames.
                        fun upload() {
                            val asked = store.platform.pickPicture { bytes -> scope.launch {
                                val got = withContext(Dispatchers.Default) { choosePhoto(bytes)?.let { store.keepPhoto(it) } }
                                if (got == null) store.notice = tr("This picture can't be read")
                                else { photo = got; mine = got; shut() }
                            } }
                            if (!asked) store.notice = tr("This device has nothing to choose a picture with")
                        }
                        // As many as fit, each as large as fills the row from edge to edge; always opened at the top. First a box to
                        // choose a photo with (a TV has none to choose), then the photo, with a cross to take it away, then the pictures.
                        BoxWithConstraints(Modifier.weight(1f, fill = false)) {
                            val across = maxWidth + 16.dp
                            val columns = (across / 88.dp).toInt().coerceAtLeast(3)
                            val own = mine
                            val rowsOf = remember(columns, own != null) { (listOfNotNull(UPLOAD.takeIf { !store.platform.isTv }, OWN.takeIf { own != null }) + pictureOrder).chunked(columns) }
                            val now = avatar.mod(PICTURES)
                            // Room for the ring and the tick at the edges, which the list would cut.
                            LazyColumn(Modifier.requiredWidth(across).focusGroup(), contentPadding = PaddingValues(vertical = 8.dp)) {
                                items(rowsOf, key = { it.last() }, contentType = { 1 }) { line ->
                                    Row(Modifier.padding(vertical = 7.dp)) { for (n in line) {
                                        val size = across / columns - 16.dp; val m = if (n == rowsOf[0][0]) Modifier.focusRequester(chosen) else Modifier
                                        if (n == UPLOAD) UploadBox(size, m) { upload() }
                                        else if (n == OWN) { if (own != null) OwnPhoto(own, size, photo != null, m, { mine = null; photo = null; if (store.platform.keys) scope.launch { chosen.take() } }) { photo = own; shut() } }
                                        else PickPicture(n, size, photo == null && n == now, m) { avatar = n; photo = null; shut() }
                                    } }
                                }
                            }
                        }
                    }
                    ProfilePart.Background -> {
                        // As many in a row as fit, the rows from edge to edge.
                        BoxWithConstraints(Modifier.weight(1f, fill = false)) {
                            val columns = ((maxWidth + 6.dp) / 76.dp).toInt().coerceAtLeast(3)
                            val rooms = Room.entries.filter { !it.seasonal || it == room || snowSeason(store.platform.today()) }
                            Column(Modifier.scrolls().padding(vertical = 8.dp).focusGroup(), Arrangement.spacedBy(14.dp)) { for (line in rooms.chunked(columns)) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp)) {
                                for (r in line) Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                                    Dot(r == room, null, 48.dp, {
                                        val c = Color(r.swatch(dark).base); val other = Color(r.swatch(dark).line)
                                        if (r == Room.System) drawBehindHalves(Color(Room.Ink.base), Color(Room.Light.base))
                                        else if (r.glass) { drawCircle(androidx.compose.ui.graphics.Brush.linearGradient(listOf(Color(0xFF7B5CFF), Color(0xFF00A6C8)))); drawArc(Color(0x55FFFFFF), -45f, 180f, true) }
                                        else drawBehindHalves(c, other)
                                    }, if (r == room) Modifier.focusRequester(chosen) else Modifier) { room = r; if (r == Room.Pink && accent == Accent.Lime) accent = Accent.Pink }
                                    Txt(r.label, type.small.copy(color = if (r == room) Ink.ivory else Ink.mute, textAlign = TextAlign.Center), Modifier.padding(top = 8.dp).fillMaxWidth(), 2)
                                }
                                repeat(columns - line.size) { Spacer(Modifier.weight(1f)) }
                            } }
                        }
                        Button(tr("Done"), null, Look.Primary, Modifier.fillMaxWidth()) { shut() }
                    }
                    ProfilePart.Lock -> Column(Modifier.weight(1f, fill = false).scrolls().padding(vertical = 6.dp), Arrangement.spacedBy(14.dp)) {
                        fun pin() { part = null; choosing = true }
                        fun word() { part = null; choosingWord = true }
                        // Whose it is and how it stands: the lock at its corner in the accent once there is one.
                        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                            Box {
                                Avatar(avatar, 60.dp, photo = photo)
                                Box(Modifier.align(Alignment.BottomEnd).offset(6.dp, 6.dp).size(28.dp).background(Ink.panel, CircleShape).padding(3.dp).background(if (pinned) Ink.pandan else Ink.line, CircleShape), Alignment.Center) { Icon(Icons.lock, 13.dp, if (pinned) Ink.on else Ink.mute) }
                            }
                            Txt(when { !pinned -> tr("Anyone on this device can open this profile."); password -> tr("A password is asked for when switching to this profile, and when the app opens on it."); else -> tr("Four digits are asked for when switching to this profile, and when the app opens on it.") }, type.small.copy(lineHeight = 18.sp), Modifier.weight(1f), 5)
                        }
                        // The two ways, each drawn as it is asked; the one in use has the accent round it.
                        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), Arrangement.spacedBy(10.dp)) {
                            LockWay(false, if (!pinned) tr("Set a PIN") else if (password) tr("Use a PIN instead") else tr("Change PIN"), pinned && !password, Modifier.weight(1f).then(if (!password) Modifier.focusRequester(chosen) else Modifier)) { pin() }
                            LockWay(true, if (!pinned) tr("Set a password") else if (password) tr("Change password") else tr("Use a password instead"), pinned && password, Modifier.weight(1f).then(if (password) Modifier.focusRequester(chosen) else Modifier)) { word() }
                        }
                        // The phone's finger or face opens it, this phone's alone: for a lock already saved, asked for as it is turned on.
                        val kind = store.biometric?.any
                        if (kind != null && pinned && old?.locked == true) { val on = old.id in store.bioHere.profiles
                            Carded { CompositionLocalProvider(LocalEnd provides End.Only) { Pick(kind.unlock, on, value = if (on) tr("On") else tr("Off"), note = tr("On this phone only"), lead = { SettingIcon(kind.icon, Hue.green, 34.dp) }) { scope.launch { store.bioProfile(old.id, !on) } } } }
                        }
                        // Asked again when the app is come back to, not only as it starts: off unless chosen, as it would be asked often.
                        if (pinned) {
                            Column(Modifier.padding(top = 4.dp), Arrangement.spacedBy(3.dp)) {
                                Txt(tr("Lock again when I leave the app"), type.label, maxLines = 2)
                                Txt(tr("Asked again when you come back to the app after this long"), type.small, maxLines = 3)
                            }
                            Carded { lockAgainChoices.forEachIndexed { i, m ->
                                val end = if (i == 0) End.First else if (i == lockAgainChoices.lastIndex) End.Last else End.Middle
                                CompositionLocalProvider(LocalEnd provides end) { Pick(if (m == 0) tr("Never") else tr("After {1} minutes", m), lockAgain == m, modifier = Modifier.parted(end.after)) { lockAgain = m } }
                            } }
                            Carded { CompositionLocalProvider(LocalEnd provides End.Only) { DangerLine(tr("Remove lock"), icon = Icons.close) { pinned = false; password = false; newPin = null; lockAgain = 0; shut() } } }
                        }
                    }
                    ProfilePart.Extensions -> Column(Modifier.weight(1f, fill = false).scrolls().padding(vertical = 6.dp), Arrangement.spacedBy(8.dp)) {
                        val was = old?.ownExtensions == true
                        fun pick(k: Kits?) { kits = k; shut() }
                        fun one(on: Boolean) = if (on) Modifier.focusRequester(chosen) else Modifier
                        Txt(if (own) tr("This profile has extensions, lists and add-ons of its own: what is added or removed in it is its alone.") else tr("This profile shares extensions, lists and add-ons with every other profile that shares them."), type.small, Modifier.padding(bottom = 4.dp), 4)
                        Pick(tr("Shared"), !own, note = tr("The same extensions as the other profiles that share theirs"), modifier = one(!own)) {
                            // Asked over the page, this panel away: it keeps the focus in itself.
                            if (was && kits != Kits.Shared) { shut(); nav.sheet = Sheet(tr("Share extensions?"), tr("This profile's own extensions go, and it gets the shared ones."), listOf(tr("Keep its own") to {}, tr("Share") to { kits = Kits.Shared; Unit })) }
                            else pick(if (was || old == null) Kits.Shared else null)
                        }
                        if (!was) Pick(if (old == null) tr("Copy from {1}", store.profile.label) else tr("Its own, starting with the shared ones"), kits == Kits.Copy, note = if (old == null) tr("Its own, starting with the extensions {1} has now", store.profile.label) else tr("What it has now becomes its own"), modifier = one(kits == Kits.Copy)) { pick(Kits.Copy) }
                        else Pick(tr("Its own"), kits == null, note = tr("Keep the extensions it has"), modifier = one(kits == null)) { pick(null) }
                        Pick(tr("Start empty"), kits == Kits.Fresh, note = tr("Its own, with no extensions yet"), modifier = one(kits == Kits.Fresh)) {
                            if (was) { shut(); nav.sheet = Sheet(tr("Start empty?"), tr("This profile's extensions go."), listOf(tr("Keep them") to {}, tr("Start empty") to { kits = Kits.Fresh; Unit })) }
                            else pick(Kits.Fresh)
                        }
                    }
                }
            }
        } }
        if (choosing) PinPad(tr("Choose a 4-digit PIN"), avatar, { true }, { newPin = it; pinned = true; password = false; choosing = false }, { choosing = false }, photo)
        if (choosingWord) PasswordPad(tr("Choose a password"), avatar, { true }, { newPin = it; pinned = true; password = true; choosingWord = false }, { choosingWord = false }, choosing = true, photo = photo)
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawBehindHalves(a: Color, b: Color) {
    drawCircle(a)
    if (a != b) drawArc(b, -45f, 180f, true)
}

/** A colour to choose, ticked where it is the one chosen; [label] is said where no word stands under it. */
@Composable
private fun Dot(on: Boolean, label: String?, size: Dp, paint: androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit, modifier: Modifier = Modifier, set: () -> Unit) =
    Box(modifier.pressable(size / 2, onClick = set).then(if (label != null) Modifier.semantics { contentDescription = label } else Modifier).size(size).drawBehind(paint).border(1.5.dp, Ink.line, CircleShape), Alignment.Center) {
        if (on) Box(Modifier.size(size * .6f).background(Ink.ivory, CircleShape), Alignment.Center) { Icon(Icons.check, size * .36f, Ink.base) }
    }

/** A group's lines in a drawer: a thin edge round them, as a light look's drawer and lines are of one colour. */
@Composable
private fun Carded(lines: @Composable ColumnScope.() -> Unit) = Column(Modifier.fillMaxWidth().border(1.dp, Ink.line, RoundedCornerShape(18.dp)), content = lines)

/** A way to lock a profile, drawn as it is asked: four digits, or a [word] being typed. The one in use ([on]) has the accent round it and a tick. */
@Composable
private fun LockWay(word: Boolean, name: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val round = RoundedCornerShape(20.dp); val tint = Ink.pandan
    Column(modifier.fillMaxHeight().pressable(20.dp, onClick = onClick).background(Ink.base, round)
        .background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(tint.copy(alpha = if (on) .2f else .1f), Color.Transparent)), round)
        .border(if (on) 2.dp else 1.dp, if (on) tint else Ink.line, round).padding(horizontal = 12.dp, vertical = 16.dp), Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally) {
        Box(Modifier.height(40.dp), Alignment.Center) {
            if (word) Row(Modifier.widthIn(max = 124.dp).fillMaxWidth().height(36.dp).background(Ink.raised, RoundedCornerShape(12.dp)).border(1.dp, Ink.line, RoundedCornerShape(12.dp)).padding(horizontal = 12.dp), Arrangement.spacedBy(5.dp), Alignment.CenterVertically) {
                repeat(6) { Box(Modifier.size(6.dp).background(Ink.ivory, CircleShape)) }
                Box(Modifier.size(2.dp, 18.dp).background(tint, RoundedCornerShape(1.dp)))
            } else Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                repeat(4) { i -> Box(Modifier.size(27.dp, 36.dp).background(Ink.raised, RoundedCornerShape(9.dp)).border(if (i == 3) 1.5.dp else 1.dp, if (i == 3) tint else Ink.line, RoundedCornerShape(9.dp)), Alignment.Center) { if (i < 3) Box(Modifier.size(8.dp).background(Ink.ivory, CircleShape)) } }
            }
        }
        Row(Modifier.weight(1f, fill = false), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            if (on) Icon(Icons.check, 15.dp, tint)
            Txt(name, LocalType.current.label.copy(textAlign = TextAlign.Center), maxLines = 3)
        }
    }
}

/** Among the pictures to choose from: the box to choose a photo with, and the person's own photo. */
private const val UPLOAD = -1
private const val OWN = -2
private val uploadIcon = Icons.huge("M12 4V15", "M7.5 8.5L12 4L16.5 8.5", "M4 16V17.5C4 19.157 5.343 20.5 7 20.5H17C18.657 20.5 20 19.157 20 17.5V16")

/** The first box of the pictures: a photo of one's own is chosen here. */
@Composable
private fun UploadBox(size: Dp, modifier: Modifier, onClick: () -> Unit) = Box(Modifier.width(size + 16.dp), Alignment.Center) {
    val line = Ink.pandan.copy(alpha = .7f)
    Box(modifier.semantics { contentDescription = tr("Choose a photo") }.pressable(size * .18f, onClick = onClick).size(size).background(Ink.pandan.copy(alpha = .12f), RoundedCornerShape(size * .18f)).drawBehind {
        drawRoundRect(line, cornerRadius = androidx.compose.ui.geometry.CornerRadius(this.size.width * .18f), style = androidx.compose.ui.graphics.drawscope.Stroke(1.5.dp.toPx(), pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx()))))
    }, Alignment.Center) { Icon(uploadIcon, size * .36f, Ink.pandan) }
}

/** The person's own photo among the pictures: ticked where it is the one, a cross at its corner takes it away (Up from it, with a remote). */
@Composable
private fun OwnPhoto(photo: String, size: Dp, on: Boolean, modifier: Modifier, remove: () -> Unit, onClick: () -> Unit) = Box(Modifier.width(size + 16.dp), Alignment.Center) {
    val face = remember { FocusRequester() }; val cross = remember { FocusRequester() }
    Box {
        Box(modifier.focusRequester(face).focusProperties { up = cross }.semantics { contentDescription = tr("Profile picture") }.pressable(size * .18f, onClick = onClick)) { Avatar(0, size, photo = photo) }
        if (on) Box(Modifier.align(Alignment.BottomEnd).offset(6.dp, 6.dp).background(Ink.pandan, CircleShape).border(2.dp, Ink.base, CircleShape).padding(5.dp)) { Icon(Icons.check, 12.dp, Ink.on) }
        // Larger to a finger than it looks.
        Box(Modifier.align(Alignment.TopEnd).offset(12.dp, (-12).dp).focusRequester(cross).focusProperties { down = face }.semantics { contentDescription = tr("Remove photo") }.pressable(18.dp, onClick = remove).size(36.dp), Alignment.Center) {
            Box(Modifier.size(24.dp).background(Ink.chili, CircleShape).border(2.dp, Ink.panel, CircleShape), Alignment.Center) { Icon(Icons.close, 11.dp, Color.White) }
        }
    }
}

/** The digit a key is, on the row above the letters or on the number pad; null for any other. */
fun digitOf(k: Key): Char? = when (k) {
    Key.Zero, Key.NumPad0 -> '0'; Key.One, Key.NumPad1 -> '1'; Key.Two, Key.NumPad2 -> '2'; Key.Three, Key.NumPad3 -> '3'; Key.Four, Key.NumPad4 -> '4'
    Key.Five, Key.NumPad5 -> '5'; Key.Six, Key.NumPad6 -> '6'; Key.Seven, Key.NumPad7 -> '7'; Key.Eight, Key.NumPad8 -> '8'; Key.Nine, Key.NumPad9 -> '9'
    else -> null
}

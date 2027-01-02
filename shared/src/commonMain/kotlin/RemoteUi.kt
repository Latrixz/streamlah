package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.put
import kotlin.math.abs
import kotlin.math.sign

/** What of the phone's remote is open: where to play [ask] (a screen alone, to control it, where it is null), or the remote. */
sealed interface RemoteView {
    /** [move]: what plays here goes there, from where it is; [cast]: the other TVs, to which this device sends the video itself. */
    class Pick(val ask: RemoteAsk?, val move: Boolean = false, val cast: (() -> Unit)? = null) : RemoteView
    /** What a screen gives this phone, or what it is the remote of on its way here ([RemoteControl.taking]). */
    data object Take : RemoteView
    data object Page : RemoteView
}

/** What a phone would put on a screen: [s] as it would open here. Null (and said why) for what no other device could play. */
fun Store.remoteAsk(s: Screen.Play): RemoteAsk? {
    val e = s.episodes[s.index]
    val m = partyMedia(s.title, e, s.episodes.size == 1 && e.number == null) ?: run { notice = tr("This can't be played on another device"); return null }
    s.whose = whose
    return RemoteAsk(s, m, space != null || saved.installed.any { i -> i.info.forAdults && i.sources.any { it.id == s.title.source } })
}

/** [s], playing here, as it would go on from [at] on another device. A copy: whose it is here stays as it is. */
fun Store.sendAsk(s: Screen.Play, at: Long): RemoteAsk? {
    val e = s.episodes[s.index]; val line = if (s.feed?.inside == false) listOf(e) else s.episodes
    val m = partyMedia(s.title, e, line.size == 1 && e.number == null) ?: run { notice = tr("This can't be played on another device"); return null }
    val c = Screen.Play(s.title, line, line.indexOf(e), at.coerceAtLeast(0), s.art, s.partial); c.whose = if (s.unkept) s.whose else whose; c.preview = s.preview
    return RemoteAsk(c, m, s.unkept || space != null || saved.installed.any { i -> i.info.forAdults && i.sources.any { it.id == s.title.source } })
}
/** Whether the player's button for it asks which device: there is another with Streamlah to choose. A TV shows the button only then. */
fun Store.sendsOn(s: Screen.Play) = s.title.type != "Live" && !s.title.trailer && s.title.source != DIRECT && s.title.source != LIVE && (remoteHost.sends || !platform.isTv && remote.sends)

private fun RemoteLive?.sign(tv: Boolean) = if (this?.tv ?: tv) Icons.tv else Icons.laptop
/** What a screen is doing, under its name. */
private fun RemoteLive?.doing(): String = when { this == null -> tr("Open Streamlah on it first"); hush -> tr("Private title"); play != null -> tr("Playing {1}", title.orEmpty()); else -> tr("Ready") }

/** The player's page, told to phones while it is open. */
@Composable
internal fun RemoteHook(store: Store, p: RemotePlayer) { DisposableEffect(p) { store.remoteHost.attach(p); onDispose { store.remoteHost.detach(p) } } }

/** [s] opened in place of what plays here, which is let go of first. */
private suspend fun Nav.playInstead(s: Screen.Play) {
    if (stack.lastOrNull() is Screen.Play) { pop(); delay(500) }
    if (mini != null) { mini = null; delay(500) }
    push(s)
}

/** What the remote draws over the app: on a phone the bar of what plays on a screen, on a TV or computer what a phone asked for. And the app's side of being controlled. */
@Composable
internal fun BoxScope.RemoteLayer(nav: Nav, wide: Boolean) {
    val store = LocalStore.current; val host = store.remoteHost
    if (host.can) {
        val scope = rememberCoroutineScope(); val life = LocalLifecycleOwner.current.lifecycle
        DisposableEffect(nav) {
            val mine = store.saved.profile
            val stage = object : RemoteStage {
                override val profile = mine
                override fun play(s: Screen.Play) { scope.launch {
                    clear(); nav.playInstead(s)
                } }
                private fun clear() { nav.sheet = null; nav.party = null; nav.visiting = null }
                override fun stop() { clear(); if (nav.stack.lastOrNull() is Screen.Play) nav.pop(); nav.mini = null }
                override fun home() { clear(); nav.stack.clear(); nav.tab = Tab.Home }
                override fun search() { clear(); nav.stack.clear(); nav.tab = Tab.Search }
                override val canBack get() = nav.stack.isNotEmpty() || nav.tab != Tab.Home || nav.sheet != null || nav.party != null || nav.visiting != null || nav.mediaOpen || nav.profileMenu != null || nav.saveTo != null || nav.tracking != null || nav.placesFor != null || nav.moveFor != null
                override fun ask(title: String, note: String, yes: () -> Unit, no: () -> Unit): () -> Unit { val s = Sheet(title, note, listOf(tr("Allow") to yes, tr("Not now") to no)); nav.sheet = s; return { if (nav.sheet === s) nav.sheet = null } }
            }
            host.stage = stage; onDispose { if (host.stage === stage) host.stage = null }
        }
        // Sync turned on or off: its line opened or closed, the others left as they are (a restart of the listening below lost what a phone said meanwhile).
        LaunchedEffect(store.sync.state.code) { host.syncChanged() }
        LaunchedEffect(store.entered, life) {
            if (!store.entered) return@LaunchedEffect
            // A computer's window put behind another app still plays; a TV's app left doesn't.
            if (store.platform.hasWindow) host.shown(true) else life.repeatOnLifecycle(Lifecycle.State.STARTED) { try { host.shown(true); kotlinx.coroutines.awaitCancellation() } finally { kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { host.shown(false) } } }
        }
        RemoteOnScreen(nav)
        host.lock?.let { RemotePin(it) { nav.closedSheet++ } }
        OnItsWay(host.handing?.name ?: store.remote.moving?.name) { host.keepHere(); store.remote.moveNot() }
        return
    }
    if (!store.platform.mobile) return
    // Locked, or left for another: what it put on a screen stops with it.
    LaunchedEffect(store.space == null) { if (store.space == null) store.remote.spaceLocked() }
    LaunchedEffect(store.sync.state.code, store.saved.remotes) { store.remote.settle() }
    // Open and in sight, a TV or computer can give it what plays there.
    val life = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(Unit) { host.shown(true) }
    LaunchedEffect(store.entered, life, host.kept.on) { if (store.entered && host.kept.on) life.repeatOnLifecycle(Lifecycle.State.STARTED) { try { store.remote.listen(true); kotlinx.coroutines.awaitCancellation() } finally { store.remote.listen(false) } } }
    LaunchedEffect(store.remote.taking) { if (store.entered && store.remote.taking != null) nav.remote = RemoteView.Take }
    OnItsWay(store.remote.moving?.name) { store.remote.moveNot() }
    val l = store.remote.now
    if (store.entered && store.remote.on != null && nav.remote == null && nav.stack.lastOrNull().let { it !is Screen.Play && it !is Screen.Read && it !is Screen.Novel })
        RemoteBar(l, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(start = 10.dp, end = 10.dp, bottom = if (nav.stack.isEmpty() && !wide) 84.dp else 12.dp).widthIn(max = 460.dp)) { nav.remote = RemoteView.Page }
}

/** What plays here goes to [name]: said at the top, over the picture, until it plays there. Left meanwhile, it stays nowhere on its way ([stay]). */
@Composable
private fun BoxScope.OnItsWay(name: String?, stay: () -> Unit) {
    if (name == null) return
    val type = LocalType.current; val phone = LocalStore.current.platform.isTv
    Row(Modifier.align(Alignment.TopEnd).windowInsetsPadding(WindowInsets.safeDrawing).clearOfTop().padding(24.dp).widthIn(max = 420.dp).shadow(18.dp, RoundedCornerShape(20.dp)).background(Ink.raised, RoundedCornerShape(20.dp)).padding(start = 16.dp, end = 20.dp, top = 12.dp, bottom = 12.dp).semantics { testTag = "remote-moving" },
        Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Icon(if (phone) Icons.phone else Icons.tv, 22.dp, Ink.pandan)
        Column(Modifier.weight(1f, fill = false)) { Txt(tr("Moving to {1}", name), type.label); Txt(tr("Plays here until it starts there"), type.small, Modifier.padding(top = 2.dp), 2) }
        // Not a place for a remote to go, over the player: Play on again stops it there.
        if (LocalStore.current.platform.hasTouch || LocalStore.current.platform.hasWindow) Round(Icons.close, tr("Keep it here"), 34.dp, Color.Transparent, onClick = stay)
    }
}

/** Over a TV's or computer's own picture: what a phone started, for a moment; and what it asked for next, as what plays comes to its end. */
@Composable
private fun BoxScope.RemoteOnScreen(nav: Nav) {
    val store = LocalStore.current; val host = store.remoteHost; val type = LocalType.current
    val m = host.started
    if (m != null && nav.stack.lastOrNull() is Screen.Play) Row(Modifier.align(Alignment.TopEnd).clearOfTop().padding(24.dp).widthIn(max = 420.dp).shadow(18.dp, RoundedCornerShape(20.dp)).background(Ink.raised, RoundedCornerShape(20.dp)).padding(start = 16.dp, end = 20.dp, top = 12.dp, bottom = 12.dp).semantics { testTag = "remote-started" },
        Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Icon(Icons.phone, 22.dp, Ink.pandan); Column { Txt(tr("Playing from a phone"), type.label); Txt(m.label, type.small, Modifier.padding(top = 2.dp)) }
    }
    val w = host.next ?: return
    val p = host.player
    // Near the end of what plays, or once it was left: by itself only at the end.
    var left by remember(w) { mutableLongStateOf(-1L) }
    LaunchedEffect(w, p) { while (true) { left = p?.its?.let { if (it.showing && !it.live && it.durationMs > 0) (it.durationMs - it.positionMs).coerceAtLeast(0) else Long.MAX_VALUE } ?: -1L; delay(500) } }
    if (p != null && left > 20_000) return
    val go = remember { FocusRequester() }; val no = remember { FocusRequester() }
    store.platform.BackHandler(true) { host.dropNext(); nav.closedSheet++ }
    if (store.platform.keys) LaunchedEffect(w) { go.take() }
    Row(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(28.dp).widthIn(max = 760.dp).fillMaxWidth().shadow(20.dp, RoundedCornerShape(22.dp)).background(Ink.raised, RoundedCornerShape(22.dp)).padding(14.dp).semantics { testTag = "remote-next" }, Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        if (!w.hushed) Wide(w.media.poster, 112.dp, 64.dp)
        Column(Modifier.weight(1f)) {
            Txt(tr("Next, chosen from a phone"), type.small); Txt(if (w.hushed) tr("Private title") else w.media.label, type.row, Modifier.padding(top = 2.dp))
            if (left in 0..20_000 && p != null) Txt(tr("Starts in {1} s", (left / 1000).toInt()), type.small, Modifier.padding(top = 2.dp))
        }
        Button(tr("Play now"), Icons.play, Look.Primary, Modifier.focusRequester(go).focusProperties { right = no }) { host.playNext(); nav.closedSheet++ }
        Button(tr("Not now"), null, Look.Plain, Modifier.focusRequester(no).focusProperties { this.left = go }) { host.dropNext(); nav.closedSheet++ }
    }
}

/** A phone in a locked profile plays something here: its PIN or password first, as when it is chosen here. */
@Composable
private fun RemotePin(l: RemoteLock, closed: () -> Unit) {
    val store = LocalStore.current; val p = l.profile
    fun say(yes: Boolean) { l.answer(yes); closed() }
    val bio = store.biometric?.any?.takeIf { p.id in store.bioHere.profiles }
    val byBio: suspend () -> Unit = { if (store.openProfileByBiometric(p)) say(true) }
    key(l) {
        if (p.password) PasswordPad(tr("Enter the password for {1}", p.label), p.avatar, { p.opens(it) }, { say(true) }, { say(false) }, photo = p.photo, bio = bio, byBio = byBio, bioAtOnce = true)
        else PinPad(tr("Enter the PIN for {1}", p.label), p.avatar, { p.opens(it) }, { say(true); store.pinOpened(p) }, { say(false) }, photo = p.photo, bio = bio, byBio = byBio, bioAtOnce = true)
    }
}

/** A wide picture, a title's poster cut to it. */
@Composable
private fun Wide(url: String?, w: Dp, h: Dp, icon: ImageVector = Icons.film) = Box(Modifier.size(w, h).clip(RoundedCornerShape(12.dp)).background(Ink.line), Alignment.Center) {
    Icon(icon, 20.dp, Ink.mute); if (url != null) coil3.compose.AsyncImage(url, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
}

/** A small round key with a name for who can't see it. */
@Composable
private fun Round(icon: ImageVector, tip: String, size: Dp = 42.dp, ground: Color = Ink.raised, tint: Color = Ink.ivory, modifier: Modifier = Modifier, onClick: () -> Unit) =
    Box(modifier.pressable(size / 2, onClick = onClick).semantics { contentDescription = tip }.size(size).background(ground, CircleShape), Alignment.Center) { Icon(icon, size * .46f, tint) }

/** Above the tabs while a screen is controlled: what plays there, paused from here; a touch opens the remote. */
@Composable
internal fun RemoteBar(l: RemoteLive?, modifier: Modifier, onOpen: () -> Unit) {
    val store = LocalStore.current; val type = LocalType.current; val r = store.remote
    val next = l?.next
    Column(modifier.fillMaxWidth().swipeAway(r.on) { r.leave() }.pressable(20.dp, onClick = onOpen).shadow(14.dp, RoundedCornerShape(20.dp)).background(Ink.raised, RoundedCornerShape(20.dp)).border(1.dp, Ink.line, RoundedCornerShape(20.dp)).padding(8.dp).semantics { testTag = "remote-bar" }) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Wide(l?.play?.let { it.word("art") ?: it.word("poster") }, 74.dp, 44.dp, if (l?.hush == true) Icons.lock else l.sign(true))
            Column(Modifier.weight(1f)) {
                Txt(if (l == null) tr("Not connected") else if (l.hush) tr("Private title") else l.title ?: tr("Phone remote"), type.label)
                Txt(if (l == null) tr("Trying again") else tr("On {1}", l.name), type.small.copy(color = if (l == null) Ink.mute else Ink.pandan), Modifier.padding(top = 1.dp))
            }
            if (l?.play != null) Round(if (l.going) Icons.pause else Icons.play, if (l.going) tr("Pause") else tr("Play"), ground = Color.Transparent) { r.say("toggle") }
            Icon(Icons.forward, 16.dp, Ink.mute, Modifier.rotate(-90f).padding(end = 6.dp))
        }
        if (!next.isNullOrEmpty()) Txt(tr("Next there: {1}", next), type.small, Modifier.padding(start = 6.dp, top = 6.dp))
    }
}

@Composable
internal fun BoxScope.RemoteDrawer(nav: Nav, v: RemoteView, slide: Modifier) {
    val store = LocalStore.current
    DisposableEffect(Unit) { store.remote.look(); onDispose { store.remote.unlook() } }
    store.platform.BackHandler(true) { if (v == RemoteView.Take) store.remote.leaveThere(); nav.remote = null; nav.closedSheet++ }
    when (v) { is RemoteView.Pick -> PickScreen(nav, v, slide); RemoteView.Take -> TakeScreen(nav, slide); RemoteView.Page -> RemotePage(nav, slide) }
}

/** What of the player's own panel is open over the remote. */
private enum class Choices { Subtitles, Episodes }
private enum class Doubt { Busy, Private, Away, Theirs }

/** Play on: this phone, or a TV or computer; and what is asked before it goes there. */
@Composable
private fun BoxScope.PickScreen(nav: Nav, v: RemoteView.Pick, slide: Modifier) {
    val store = LocalStore.current; val type = LocalType.current; val r = store.remote; val host = store.remoteHost; val ask = v.ask; val move = v.move
    val first = remember { FocusRequester() }
    if (move && store.platform.keys) LaunchedEffect(Unit) { first.take() }
    // From where it is now: the list may have been open a while.
    fun now() = host.player?.let { p -> store.sendAsk(p.shown, p.its.liveMs) } ?: ask!!
    var doubt by remember { mutableStateOf<Pair<Doubt, String>?>(null) }
    fun close() { nav.remote = null; nav.closedSheet++ }
    fun here() { close(); ask?.let { nav.push(it.play) } }
    fun go(key: String, later: Boolean = false) {
        if (move) { val a = now(); close()
            r.move(a, key) {
                if (nav.stack.lastOrNull().let { it is Screen.Play && it.title.name == a.play.title.name }) nav.pop()
                if (nav.mini?.title?.name == a.play.title.name) nav.mini = null
                if (store.platform.mobile) nav.remote = RemoteView.Page else r.leave()
            }
            return }
        if (ask != null) r.play(ask, key, later) else r.take(key); nav.remote = RemoteView.Page }
    fun pick(l: RemoteLive, sure: Boolean = false) {
        if (ask == null) go(l.key)
        else if (ask.hushed && !r.mine(l.key)) doubt = Doubt.Theirs to l.key
        else if (ask.hushed && !l.near) doubt = Doubt.Away to l.key
        else if (ask.hushed && !sure) doubt = Doubt.Private to l.key
        else if (l.play != null) doubt = Doubt.Busy to l.key
        else go(l.key)
    }
    Drawer(::close, slide, 460.dp, fit = true, modifier = Modifier.takesArrows()) {
        val d = doubt; val l = d?.let { r.live[it.second] }
        // What is asked before it goes takes a remote's focus as it comes; put away, the list has it again.
        val ask2 = remember(d?.first) { FocusRequester() }; val again = Modifier.focusRequester(ask2); var asked by remember { mutableStateOf(false) }
        if (move && store.platform.keys) LaunchedEffect(d) { if (d != null) { asked = true; ask2.take() } else if (asked) first.take() }
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 18.dp, end = 18.dp, bottom = 22.dp).focusGroup()) {
            if (d == null || l == null && d.first !in setOf(Doubt.Away, Doubt.Theirs)) {
                // The first there is to press, for a remote.
                var one = first as FocusRequester?; fun firstOne() = one?.also { one = null }?.let { Modifier.focusRequester(it) } ?: Modifier
                if (ask == null) Txt(tr("Control a screen"), type.title, Modifier.padding(horizontal = 6.dp))
                else Shown(ask.play.art ?: ask.media.poster, tr("Play on"), ask.media.title, ask.media.label.removePrefix(ask.media.title).removePrefix("  ·  ").ifEmpty { null }, 0.dp)
                Spacer(Modifier.height(16.dp))
                val lines = mutableListOf<PickLine>()
                if (ask != null && !move) lines += PickLine(Icons.phone, tr("This phone"), tr("Watch here"), filled = true) { here() }
                val takers = if (move && (ask?.hushed != true || host.hushed)) host.takers else emptyList()
                for (x in takers) lines += PickLine(Icons.phone, x.name, if (x.key != null) tr("Ready") else tr("Open Streamlah on it first"), x.key != null, modifier = if (x.key != null) firstOne() else Modifier) { x.key?.let { k -> val a = now(); close(); host.handOver(k, a) } }
                // A phone's private title goes back to that phone and nowhere else.
                val rows = if (move && host.hushed) emptyList() else r.rows
                for (x in rows) { val on = x.key != null && x.key == r.on
                    lines += PickLine(x.live.sign(x.tv), x.name, x.live.doing(), x.live != null, on, on && ask == null, x.live?.play != null, if (x.live != null) firstOne() else Modifier) { x.live?.let(::pick) } }
                if (move) {
                    if (rows.isEmpty() && takers.isEmpty()) lines += PickLine(Icons.tv, null, tr("Open Streamlah on the other device and it shows here by itself, if it is on your sync."), false) {}
                    if (v.cast != null) lines += PickLine(PlayerIcons.cast, tr("Cast or AirPlay"), tr("Any other TV. This device sends it the video"), modifier = firstOne()) { close(); v.cast.invoke() }
                } else lines += PickLine(Icons.plus, tr("Add a TV or computer"), if (rows.isEmpty() && store.sync.on) tr("Open Streamlah on it, or use its code") else tr("With the code on its screen")) { close(); nav.openSetting(Part.Remote) }
                for ((i, x) in lines.withIndex()) key(x.icon, x.name, i) {
                    Box(Modifier.overNeighboursWhenLit().parted(i > 0, 72.dp)) { ScreenLine(x, if (lines.size == 1) End.Only else when (i) { 0 -> End.First; lines.lastIndex -> End.Last; else -> End.Middle }) }
                }
                if (move && v.cast == null) Button(tr("Cancel"), null, Look.Quiet, Modifier.fillMaxWidth().padding(top = 14.dp).then(firstOne())) { close() }
            } else when (d.first) {
                Doubt.Busy -> {
                    Shown(l?.play?.let { it.word("art") ?: it.word("poster") }, tr("{1} is playing", l!!.name), if (l.hush) tr("Private title") else l.title.orEmpty(), l.line)
                    Icon(Icons.forward, 18.dp, Ink.mute, Modifier.padding(start = 52.dp, top = 8.dp, bottom = 8.dp).rotate(90f))
                    Shown(ask!!.play.art ?: ask.media.poster, tr("You chose"), ask.media.title, ask.media.label.removePrefix(ask.media.title).removePrefix("  ·  ").ifEmpty { null })
                    Spacer(Modifier.height(18.dp))
                    if (!move) Wider(tr("Play next, when it ends"), Icons.next, Look.Primary) { go(l.key, later = true) }
                    Wider(tr("Replace it now"), Icons.refresh, if (move) Look.Primary else Look.Plain, again) { go(l.key) }
                    Wider(tr("Cancel"), null, Look.Quiet) { doubt = null }
                }
                Doubt.Private -> Lock(tr("Play this on {1}?", l!!.name), tr("It is private. Anyone in the room will see it.")) {
                    Wider(tr("Play it there"), l.sign(true), Look.Primary, again) { pick(l, sure = true) }
                    if (!move) Wider(tr("Watch here"), Icons.phone) { here() }
                    Wider(tr("Cancel"), null, Look.Quiet) { doubt = null }
                }
                Doubt.Away, Doubt.Theirs -> Lock(if (d.first == Doubt.Away) tr("Not while you're away") else tr("Not on this screen"),
                    tr("Private titles play only on screens of your own sync, with this phone on the same Wi-Fi.")) {
                    if (!move) Wider(tr("Watch here"), Icons.phone, Look.Primary) { here() }
                    Wider(tr("Cancel"), null, Look.Quiet, if (move) again else Modifier) { doubt = null }
                }
            }
        }
    }
}

/** "Carry on here?": what a screen gives this phone, asked first; then how it goes, until it opens. */
@Composable
private fun BoxScope.TakeScreen(nav: Nav, slide: Modifier) {
    val store = LocalStore.current; val type = LocalType.current; val r = store.remote; val t = r.taking
    fun close() { nav.remote = null; nav.closedSheet++ }
    fun no() { r.leaveThere(); close() }
    if (t == null) { LaunchedEffect(Unit) { if (nav.remote == RemoteView.Take) close() }; return }
    Drawer(::no, slide, 460.dp, fit = true) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 18.dp, end = 18.dp, bottom = 22.dp).semantics { testTag = "remote-take" }) {
            Txt(if (t.step == null || t.step == RemoteStep.Missing) tr("Carry on here?") else tr("Coming to this phone"), type.title, Modifier.padding(horizontal = 6.dp))
            Txt(tr("On {1}", t.from), type.small, Modifier.padding(horizontal = 6.dp).padding(top = 3.dp, bottom = 14.dp))
            if (t.hush) Box(Modifier.fillMaxWidth().height(120.dp).background(Ink.line, RoundedCornerShape(18.dp)), Alignment.Center) { Icon(Icons.lock, 30.dp, Ink.mute) }
            else Box(Modifier.fillMaxWidth().aspectRatio(16 / 9f).clip(RoundedCornerShape(18.dp)).background(Ink.line), Alignment.Center) {
                Icon(Icons.film, 30.dp, Ink.mute); (t.art ?: t.media?.poster)?.let { coil3.compose.AsyncImage(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                if (t.dur > 0) Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(5.dp).background(Color(0x59FFFFFF))) { Box(Modifier.fillMaxWidth((t.at.toFloat() / t.dur).coerceIn(0f, 1f)).fillMaxHeight().background(Ink.pandan)) }
            }
            Txt(if (t.hush) tr("Private title") else t.media?.label.orEmpty(), type.row, Modifier.padding(horizontal = 6.dp).padding(top = 14.dp), 2)
            when (t.step) {
                null -> {
                    if (t.at > 0) Txt(length(t.at), type.small, Modifier.padding(horizontal = 6.dp).padding(top = 3.dp))
                    Spacer(Modifier.height(10.dp))
                    Wider(tr("Watch here"), Icons.phone, Look.Primary) { r.takeHere { s -> store.scope.launch { close(); nav.playInstead(s) } } }
                    Wider(tr("Not now")) { no() }
                }
                RemoteStep.Missing -> { Said(tr("No source here has it. It plays on there"), false, Modifier.padding(top = 12.dp)); Spacer(Modifier.height(8.dp)); Wider(tr("Close")) { no() } }
                else -> {
                    Column(Modifier.padding(horizontal = 6.dp).padding(top = 10.dp)) {
                        StepLine(tr("Reached {1}", t.from), true, false)
                        StepLine(if (t.step == RemoteStep.Adding) tr("Adding its extension here") else tr("Looking for it here"), false, true)
                    }
                    Wider(tr("Cancel")) { no() }
                }
            }
        }
    }
}

@Composable
private fun StepLine(text: String, done: Boolean, now: Boolean) = Row(Modifier.padding(vertical = 7.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
    Box(Modifier.size(24.dp).background(Ink.raised, CircleShape), Alignment.Center) { if (done) Icon(Icons.check, 14.dp, Hue.green) else if (now) Box(Modifier.size(9.dp).background(Ink.pandan, CircleShape)) }
    Txt(text, LocalType.current.label.copy(color = if (now) Ink.ivory else Ink.mute), maxLines = 2)
}

@Composable private fun Wider(text: String, icon: ImageVector? = null, look: Look = Look.Plain, modifier: Modifier = Modifier, onClick: () -> Unit) = Button(text, icon, look, modifier.fillMaxWidth().padding(top = 8.dp), onClick = onClick)

/** A line of Play on: a device, or a way to one. [on]: the screen controlled now. [filled]: its sign on the accent. [busy]: something plays there. Without a [name] it only tells. */
private class PickLine(val icon: ImageVector, val name: String?, val note: String, val ready: Boolean = true, val on: Boolean = false, val filled: Boolean = false, val busy: Boolean = false, val modifier: Modifier = Modifier, val onClick: () -> Unit)

/** [x] as one of a card of lines, its ends round where the card's are. */
@Composable
private fun ScreenLine(x: PickLine, end: End) {
    val type = LocalType.current
    Row(x.modifier.fillMaxWidth().then(if (x.name == null) Modifier else Modifier.pressable(16.dp, inside = end.ring) { if (x.ready) x.onClick() }).background(Ink.lineAt(.45f), end.shape).padding(horizontal = 14.dp, vertical = 12.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Box(Modifier.size(44.dp).background(if (x.filled) Ink.pandan else Ink.line, RoundedCornerShape(14.dp)), Alignment.Center) { Icon(x.icon, 21.dp, if (x.filled) Ink.on else if (x.on) Ink.pandan else if (x.ready) Ink.ivory else Ink.mute) }
        Column(Modifier.weight(1f)) {
            if (x.name != null) Txt(x.name, type.label.copy(fontSize = 15.sp, color = if (x.ready) Ink.ivory else Ink.mute), maxLines = 2)
            Txt(x.note, if (x.busy) type.small.copy(color = Ink.pandan) else type.small, Modifier.padding(top = 2.dp), if (x.name == null) 5 else 2)
        }
        if (x.ready) Icon(Icons.forward, 17.dp, Ink.mute)
    }
}

@Composable
private fun Shown(url: String?, over: String, title: String, line: String?, edge: Dp = 6.dp) {
    val type = LocalType.current
    Row(Modifier.fillMaxWidth().padding(horizontal = edge), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Wide(url, 112.dp, 64.dp); Column(Modifier.weight(1f)) { Txt(over, type.small); Txt(title, type.row, Modifier.padding(top = 2.dp)); if (line != null) Txt(line, type.small, Modifier.padding(top = 2.dp)) }
    }
}

@Composable
private fun ColumnScope.Lock(title: String, note: String, buttons: @Composable ColumnScope.() -> Unit) {
    val type = LocalType.current
    Box(Modifier.align(Alignment.CenterHorizontally).padding(top = 4.dp, bottom = 14.dp).size(58.dp).background(Ink.line, CircleShape), Alignment.Center) { Icon(Icons.lock, 26.dp, Ink.pandan) }
    Txt(title, type.title.copy(textAlign = TextAlign.Center), Modifier.fillMaxWidth(), 3)
    Txt(note, type.body.copy(textAlign = TextAlign.Center), Modifier.fillMaxWidth().padding(horizontal = 14.dp).padding(top = 8.dp, bottom = 10.dp), 5)
    buttons()
}

/** The remote: what plays on the screen controlled and its controls, or a ring to go about it with. */
@Composable
private fun BoxScope.RemotePage(nav: Nav, slide: Modifier) {
    val store = LocalStore.current; val type = LocalType.current; val r = store.remote
    val l = r.now
    fun close() { nav.remote = null; nav.closedSheet++ }
    if (r.on == null) { LaunchedEffect(Unit) { close() }; return }
    // Nothing on yet: the ring, or the touchpad where that was used last; something put on: its controls.
    val feel = store.prefs.orders.remote
    var part by remember { mutableIntStateOf(if (l?.play == null && l?.step == null) { if (feel.pad) 2 else 1 } else 0) }
    fun turn(to: Int) { part = to; if (to > 0 && (to == 2) != feel.pad) store.setPrefs { it.copy(orders = it.orders.copy(remote = it.orders.remote.copy(pad = to == 2))) } }
    LaunchedEffect(l?.step) { if (l?.step == RemoteStep.Locked || l?.step == RemoteStep.Finding || l?.step == RemoteStep.Adding || l?.step == RemoteStep.Loading) part = 0 }
    var name by remember { mutableStateOf("") }; if (l != null) name = l.name
    var open by remember { mutableStateOf<Choices?>(null) }; if (l?.play == null || part != 0 || l.hush && open == Choices.Episodes) open = null
    val art = l?.takeIf { part == 0 }?.play?.let { it.word("art") ?: it.word("poster") }
    // The phone's volume keys are the screen's while this is open, where its volume can be set. The page has the focus for them, again once what lay over it is gone.
    val keys = remember { FocusRequester() }; val byKeys = store.platform.volumeKeys && feel.volumeKeys
    if (byKeys) LaunchedEffect(part, l?.typing == null, open, nav.sheet == null) { if (nav.sheet == null && open == null) keys.take() }
    Box(Modifier.fillMaxSize().then(slide).background(Ink.base).then(if (!byKeys) Modifier else Modifier.focusRequester(keys).onPreviewKeyEvent { k ->
        if (k.key != Key.VolumeUp && k.key != Key.VolumeDown || r.now?.volume == null) false
        else { if (k.type == KeyEventType.KeyDown) r.louder(if (k.key == Key.VolumeUp) .05f else -.05f); true }
    }.focusable()).pointerInput(Unit) { detectTapGestures { } }.semantics { testTag = "remote-page" }) {
        if (art != null) Box(Modifier.fillMaxWidth().fillMaxHeight(.6f)) {
            coil3.compose.AsyncImage(art, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Ink.base.copy(alpha = .62f), .4f to Ink.base.copy(alpha = .2f), 1f to Ink.base)))
        }
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).widthIn(max = 520.dp).align(Alignment.TopCenter).padding(horizontal = 18.dp)) {
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                Box(Modifier.pressable(21.dp, onClick = ::close).semantics { contentDescription = tr("Close") }.size(42.dp).then(if (Ink.glass) Modifier.glassy(CircleShape) else Modifier.background(Ink.panel.copy(alpha = .8f), CircleShape)), Alignment.Center) { Icon(Icons.forward, 18.dp, Ink.ivory, Modifier.rotate(90f)) }
                Column(Modifier.weight(1f).pressable(14.dp) { nav.remote = RemoteView.Pick(null) }.padding(vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { Box(Modifier.size(8.dp).background(if (l != null) Hue.green else Ink.mute, CircleShape)); Txt(name.ifEmpty { tr("Phone remote") }, type.label.copy(fontSize = 15.sp)) }
                    Txt(if (l == null) tr("Not connected") else if (l.near) tr("On the same Wi-Fi") else tr("You are away from it"), type.small.copy(color = if (art != null) Ink.ivory else Ink.mute), Modifier.padding(top = 1.dp))
                }
                Round(Icons.close, tr("Stop controlling it"), ground = Ink.panel.copy(alpha = .8f)) { r.leave(); close() }
            }
            SlidingChoice(listOf(tr("Playing"), tr("Remote"), tr("Touchpad")), part, Modifier.fillMaxWidth().padding(top = 14.dp, bottom = if (part == 2) 14.dp else 0.dp), height = 42.dp, fill = true) { turn(it) }
            if (part > 0) Ring(l, part == 2, Modifier.weight(1f))
            else if (l == null) Middle(Icons.cloud, tr("Not connected"), tr("Is Streamlah still open on {1}? What plays there goes on by itself.", name))
            else {
                val step = l.step
                if (step != null && step != RemoteStep.Queued && !(step == RemoteStep.Loading && l.play != null && !l.waits)) Steps(l, step, Modifier.weight(1f)) { r.stop(); close() }
                else if (l.play == null) Middle(l.sign(true), tr("Nothing is playing"), tr("Choose something here and tap the TV sign beside Play."))
                else Playing(nav, l, Modifier.weight(1f), { open = it }) { r.watchHere { s -> store.scope.launch { close(); nav.playInstead(s) } } }
            }
        }
        if (l != null) Slides(open) { x, up -> if (x == Choices.Subtitles) RemoteSubtitles(l, up) { open = null } else RemoteEpisodes(l, up) { open = null } }
    }
}

@Composable
private fun ColumnScope.Middle(icon: ImageVector, title: String, note: String) {
    val type = LocalType.current
    Column(Modifier.weight(1f).fillMaxWidth(), Arrangement.Center, Alignment.CenterHorizontally) {
        Icon(icon, 40.dp, Ink.mute); Txt(title, type.title, Modifier.padding(top = 16.dp)); Txt(note, type.body.copy(textAlign = TextAlign.Center), Modifier.padding(top = 8.dp, start = 20.dp, end = 20.dp), 4)
    }
}

/** How putting it on goes: from away nobody sees the screen. */
@Composable
private fun Steps(l: RemoteLive, step: RemoteStep, modifier: Modifier, onStop: () -> Unit) {
    val type = LocalType.current; val r = LocalStore.current.remote
    val wrong = when (step) {
        RemoteStep.Missing -> if (r.sent?.hushed == true) tr("{1} has no source with it. For a private title none is added by itself", l.name) else tr("{1} has no source with it, and none could be added", l.name); RemoteStep.Failed -> tr("None of its streams played there")
        RemoteStep.Declined -> tr("Someone there said not now"); RemoteStep.Away -> tr("Private titles play only on screens of your own sync, with this phone on the same Wi-Fi."); else -> null }
    Column(modifier.fillMaxWidth().padding(bottom = 26.dp), Arrangement.Bottom) {
        Txt(l.state.word("about") ?: r.sent?.takeIf { !it.hushed }?.media?.label ?: tr("Private title"), type.hero.copy(fontSize = 30.sp, lineHeight = 33.sp), Modifier.padding(bottom = 22.dp), 3)
        StepLine(tr("Reached {1}", l.name), true, false)
        if (step == RemoteStep.Asking) StepLine(tr("Waiting for someone there to say yes"), false, true)
        else if (step == RemoteStep.Locked) StepLine(tr("Waiting for {1} to be unlocked there", LocalStore.current.profile.label), false, true)
        else if (wrong == null) { if (step == RemoteStep.Adding) StepLine(tr("Adding its extension there"), false, true)
            StepLine(tr("Looking for it on its sources"), step == RemoteStep.Loading, step == RemoteStep.Finding); StepLine(tr("Loading it there"), false, step == RemoteStep.Loading) }
        else Said(wrong, false, Modifier.padding(top = 8.dp))
        Button(if (wrong == null) tr("Cancel") else tr("Close"), null, Look.Plain, Modifier.fillMaxWidth().padding(top = 18.dp), onClick = onStop)
    }
}

/** What plays there, and all the player's own controls. */
@Composable
private fun Playing(nav: Nav, l: RemoteLive, modifier: Modifier, onOpen: (Choices) -> Unit, onHere: () -> Unit) {
    val store = LocalStore.current; val type = LocalType.current; val r = store.remote
    var tick by remember { mutableIntStateOf(0) }; LaunchedEffect(Unit) { while (true) { delay(500); tick++ } }
    val at = remember(tick, l) { l.position(store.platform.now()) }
    var held by remember { mutableStateOf<Float?>(null) }
    LaunchedEffect(held) { val h = held ?: return@LaunchedEffect; delay(280); r.say("seek") { put("ms", (h * l.dur).toLong()) }; delay(1500); held = null }
    fun by(s: Int) { val t = (l.position(store.platform.now()) + s * 1000L).coerceAtLeast(0); r.say("seek") { put("ms", t) } }
    val live = l.play?.isOn("live") == true; val i = l.play?.longOf("i")?.toInt() ?: 0; val of = l.play?.longOf("of")?.toInt() ?: 1
    fun choose(title: String, names: List<String>, chosen: Int, f: (Int) -> Unit) { nav.sheet = Sheet(title, null, names.mapIndexed { n, w -> w to { f(n) } }, chosen) }
    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState(), reverseScrolling = true).padding(bottom = 18.dp), Arrangement.Bottom) {
        if (l.hush) Column(Modifier.fillMaxWidth().padding(vertical = 18.dp).height(190.dp).background(Ink.raised, RoundedCornerShape(24.dp)), Arrangement.Center, Alignment.CenterHorizontally) {
            Icon(Icons.lock, 32.dp, Ink.mute); Txt(tr("Private title"), type.row, Modifier.padding(top = 12.dp)); Txt(tr("Its name and picture are hidden"), type.small, Modifier.padding(top = 4.dp))
        } else {
            Txt(l.title.orEmpty(), type.hero.copy(fontSize = 32.sp, lineHeight = 35.sp), maxLines = 2)
            l.line?.let { Txt(it, type.body.copy(color = Ink.ivory), Modifier.padding(top = 6.dp)) }
        }
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            if (!live && l.dur > 0) {
                DialTrack(held ?: (at.toFloat() / l.dur), false, Modifier.padding(top = 12.dp)) { held = it }
                Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), Arrangement.SpaceBetween) { val t = held?.let { (it * l.dur).toLong() } ?: at; Txt(length(t), type.small); Txt("-" + length(l.dur - t), type.small) }
            } else if (live) Txt(tr("Live"), type.small.copy(color = Ink.pandan), Modifier.padding(top = 14.dp))
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                val clear = Color.Transparent
                Round(Icons.previous, tr("Previous episode"), 52.dp, clear, if (i > 0 && !l.hush) Ink.ivory else Ink.line) { if (i > 0 && !l.hush) r.say("go") { put("i", i - 1) } }
                Round(Icons.rewind, tr("Back {1} seconds", 10), 52.dp, clear, if (live) Ink.line else Ink.ivory) { if (!live) by(-10) }
                Round(if (l.going) Icons.pause else Icons.play, if (l.going) tr("Pause") else tr("Play"), 72.dp, Ink.pandan, Ink.on) { r.say("toggle") }
                Round(Icons.ahead, tr("Forward {1} seconds", 10), 52.dp, clear, if (live) Ink.line else Ink.ivory) { if (!live) by(10) }
                Round(Icons.next, tr("Next episode"), 52.dp, clear, if (i + 1 < of && !l.hush) Ink.ivory else Ink.line) { if (i + 1 < of && !l.hush) r.say("go") { put("i", i + 1) } }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 14.dp)) {
            val subs = l.tracks("subs"); val sound = l.tracks("audio"); val streams = l.words("streams"); val eps = l.words("eps")
            val heights = (l.play?.get("heights") as? kotlinx.serialization.json.JsonArray).orEmpty().mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.content?.toIntOrNull() }
            Under(Icons.captions, tr("Subtitles"), subs.isNotEmpty() || l.tracks("subs2").isNotEmpty()) { onOpen(Choices.Subtitles) }
            Under(Icons.sound, tr("Audio"), sound.size > 1) { choose(tr("Audio"), sound.map { it.second }, sound.indexOfFirst { it.third }) { n -> r.say("audio") { put("id", sound[n].first) } } }
            Under(Icons.options, tr("Quality"), streams.size > 1 || heights.isNotEmpty()) {
                if (heights.isNotEmpty() && streams.size <= 1) choose(tr("Quality"), listOf(tr("Auto")) + heights.map { "${it}p" }, heights.indexOf(l.play?.longOf("height")?.toInt() ?: 0) + 1) { n -> r.say("height") { put("h", if (n == 0) 0 else heights[n - 1]) } }
                else choose(tr("Quality"), streams, l.play?.longOf("stream")?.toInt() ?: -1) { n -> r.say("stream") { put("i", n) } } }
            if (!l.hush && of > 1) Under(Icons.lines, tr("Episodes"), eps.size > 1) { onOpen(Choices.Episodes) }
            Under(Icons.phone, tr("Watch here"), true, onHere)
        }
        Loudness(l)
        if (!l.next.isNullOrEmpty()) Row(Modifier.fillMaxWidth().padding(top = 12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) { Txt(tr("Next there: {1}", l.next!!), type.small, Modifier.weight(1f)); Round(Icons.close, tr("Not next"), 32.dp) { r.say("unqueue") } }
        Button(tr("Stop it there"), null, if (l.hush) Look.Danger else Look.Plain, Modifier.fillMaxWidth().padding(top = 14.dp)) { r.stop() }
        if (l.hush && store.space != null) Txt(tr("Locking your private space stops it too"), type.small.copy(textAlign = TextAlign.Center), Modifier.fillMaxWidth().padding(top = 10.dp), 2)
    }
}

@Composable
private fun RowScope.Under(icon: ImageVector, name: String, ready: Boolean, onClick: () -> Unit) {
    val type = LocalType.current
    Column(Modifier.weight(1f).pressable(14.dp) { if (ready) onClick() }.padding(vertical = 8.dp, horizontal = 2.dp), Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
        Icon(icon, 23.dp, if (ready) Ink.ivory else Ink.line); Txt(name, type.small.copy(fontSize = 11.sp, textAlign = TextAlign.Center, color = if (ready) Ink.mute else Ink.line), maxLines = 2)
    }
}

/** The screen's own volume, where it can be set from the app; its sign silences it, and brings it back. */
@Composable
private fun Loudness(l: RemoteLive) {
    val r = LocalStore.current.remote; val v = r.loud ?: l.volume ?: return
    var held by remember { mutableStateOf<Float?>(null) }
    LaunchedEffect(held) { val h = held ?: return@LaunchedEffect; delay(120); r.volume(h); delay(1200); held = null }
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        val none = (held ?: v) <= 0f
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) { Round(if (none) Icons.mute else Icons.sound, if (none) tr("Unmute") else tr("Mute"), 42.dp, Color.Transparent, Ink.mute) { held = null; r.mute() }; DialTrack(held ?: v, false, Modifier.weight(1f).semantics { contentDescription = tr("Volume") }) { held = it } }
    }
}

/** The ring, arrows round OK (held, an arrow goes on), or the [pad], swiped on. Each key is felt as the person set it. Under it Back, Home, Search and Menu, and what is typed there. */
@Composable
private fun Ring(l: RemoteLive?, pad: Boolean, modifier: Modifier) {
    val store = LocalStore.current; val type = LocalType.current; val r = store.remote; val felt = LocalHapticFeedback.current
    fun press(k: RemoteKey) {
        if (k == RemoteKey.Menu && r.now?.menu != true) return
        val f = store.prefs.orders.remote
        // A text handle's tick was too faint to feel on many phones.
        when (f.buzz) { Buzz.Off -> {}; Buzz.Gentle -> felt.performHapticFeedback(HapticFeedbackType.VirtualKey); Buzz.Firm -> felt.performHapticFeedback(HapticFeedbackType.LongPress) }
        if (f.click) store.platform.click()
        r.press(k)
    }
    @Composable fun arrow(k: RemoteKey, name: String, turn: Float, at: Modifier) {
        val scope = rememberCoroutineScope()
        Box(at.size(92.dp).pointerInput(k) { awaitEachGesture {
            awaitFirstDown(); press(k)
            val on = scope.launch { delay(420); while (true) { press(k); delay(130) } }
            try { waitForUpOrCancellation() } finally { on.cancel() }
        } }.semantics { contentDescription = name; onClick { press(k); true } }, Alignment.Center) { Icon(Icons.forward, 26.dp, Ink.ivory, Modifier.rotate(turn)) }
    }
    // The pad has what is left by all under it, so nothing of that is out of sight.
    BoxWithConstraints(modifier.fillMaxWidth()) { val tall = (maxHeight - 236.dp - (if (l?.typing != null) 86.dp else 0.dp) - if (l?.play != null) 86.dp else 0.dp).coerceIn(200.dp, 420.dp)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), Arrangement.spacedBy(26.dp), Alignment.CenterHorizontally) {
        if (!pad) Spacer(Modifier.height(6.dp))
        if (pad) Pad(Modifier.fillMaxWidth().height(tall)) { press(it) }
        // Left is left, whatever is read.
        else CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) { Box(Modifier.size(280.dp).background(Brush.verticalGradient(listOf(Ink.line, Ink.raised)), CircleShape).border(1.dp, Ink.line, CircleShape)) {
            arrow(RemoteKey.Up, tr("Up"), -90f, Modifier.align(Alignment.TopCenter)); arrow(RemoteKey.Down, tr("Down"), 90f, Modifier.align(Alignment.BottomCenter))
            arrow(RemoteKey.Left, tr("Left"), 180f, Modifier.align(Alignment.CenterStart)); arrow(RemoteKey.Right, tr("Right"), 0f, Modifier.align(Alignment.CenterEnd))
            Box(Modifier.align(Alignment.Center).size(112.dp).background(Ink.base, CircleShape).padding(8.dp).pressable(48.dp, onLong = { press(RemoteKey.Menu) }) { press(RemoteKey.Ok) }.fillMaxSize().background(Ink.pandan, CircleShape), Alignment.Center) { Txt(tr("OK"), type.row.copy(color = Ink.on, fontSize = 20.sp)) }
        } }
        Row(Modifier.fillMaxWidth()) {
            for ((k, icon, name) in listOfNotNull(Triple(RemoteKey.Back, Icons.back, tr("Back")), Triple(RemoteKey.Home, Icons.home, tr("Home")), Triple(RemoteKey.Search, Icons.search, tr("Search")), if (l?.menu == true) Triple(RemoteKey.Menu, Icons.dots, tr("Menu")) else null))
                Column(Modifier.weight(1f), Arrangement.spacedBy(7.dp), Alignment.CenterHorizontally) { Round(icon, name, 58.dp) { press(k) }; Txt(name, type.small.copy(textAlign = TextAlign.Center), maxLines = 2) }
        }
        l?.typing?.let { there -> TypeThere(there) }
        if (l != null) Loudness(l)
        if (l?.play != null) RemoteNow(l)
        Spacer(Modifier.height(10.dp))
    } }
}

/** How far a finger goes on the [Pad] for its first step, so a flick is one, and for each after it. */
private val FIRST_STEP = 22.dp; private val EACH_STEP = 52.dp

/** The touchpad: a swipe goes that way, further the longer it is; a tap is OK, and held it is Menu. A light follows the finger. */
@Composable
private fun Pad(modifier: Modifier, onKey: (RemoteKey) -> Unit) {
    val press by rememberUpdatedState(onKey); var at by remember { mutableStateOf<Offset?>(null) }; val light = Ink.pandan
    Box(modifier.clip(RoundedCornerShape(28.dp)).background(Brush.verticalGradient(listOf(Ink.line, Ink.raised))).border(1.dp, Ink.line, RoundedCornerShape(28.dp))
        .drawBehind { at?.let { drawCircle(Brush.radialGradient(listOf(light.copy(alpha = .45f), light.copy(alpha = 0f)), it, 70.dp.toPx()), 70.dp.toPx(), it) } }
        .pointerInput(Unit) { awaitEachGesture {
            val down = awaitFirstDown(); down.consume(); at = down.position
            var from = down.position
            /** The finger now; null once it is lifted. */
            suspend fun AwaitPointerEventScope.next(): Offset? { val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: return null; c.consume(); return if (c.pressed) c.position.also { at = it } else null }
            /** A step from [from] towards [to], where it is [far] enough. */
            fun step(to: Offset, far: Float): Boolean {
                val d = to - from; val along = abs(d.x) >= abs(d.y)
                if ((if (along) abs(d.x) else abs(d.y)) < far) return false
                press(if (along) { if (d.x > 0) RemoteKey.Right else RemoteKey.Left } else if (d.y > 0) RemoteKey.Down else RemoteKey.Up)
                from = if (along) Offset(from.x + sign(d.x) * far, to.y) else Offset(to.x, from.y + sign(d.y) * far)
                return true
            }
            try {
                val went = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) { while (true) { val p = next() ?: return@withTimeoutOrNull false; if (step(p, FIRST_STEP.toPx())) return@withTimeoutOrNull true }; @Suppress("UNREACHABLE_CODE") false }
                if (went == false) press(RemoteKey.Ok) else {
                    if (went == null) press(RemoteKey.Menu)
                    while (true) { val p = next() ?: break; if (went == true) while (step(p, EACH_STEP.toPx())) Unit }
                }
            } finally { at = null }
        } }
        .semantics { contentDescription = tr("Touchpad"); testTag = "remote-pad"; onClick { press(RemoteKey.Ok); true }
            customActions = listOf(RemoteKey.Up to tr("Up"), RemoteKey.Down to tr("Down"), RemoteKey.Left to tr("Left"), RemoteKey.Right to tr("Right"), RemoteKey.Menu to tr("Menu")).map { (k, w) -> CustomAccessibilityAction(w) { press(k); true } } },
        Alignment.Center) { Txt(tr("Swipe to move, tap for OK"), LocalType.current.body.copy(textAlign = TextAlign.Center), Modifier.padding(24.dp), 3) }
}

/** Typed here with the phone's keyboard, written there as it is. */
@Composable
private fun TypeThere(there: String) {
    val store = LocalStore.current; val text = remember { TextFieldState(there) }; var mine by remember { mutableStateOf(there) }
    LaunchedEffect(Unit) { snapshotFlow { text.text.toString() }.collect { if (it != mine) { mine = it; store.remote.say("text") { put("text", it) } } } }
    // Written there meanwhile, by the TV's own remote.
    LaunchedEffect(there) { delay(1200); if (there != mine) { mine = there; text.setTextAndPlaceCursorAtEnd(there) } }
    Field(text, tr("Type here, it shows there"), Modifier.fillMaxWidth(), icon = Icons.edit, onClear = { text.clearText() }) {}
}

@Composable
private fun RemoteNow(l: RemoteLive) {
    val type = LocalType.current; val r = LocalStore.current.remote
    Row(Modifier.fillMaxWidth().background(Ink.raised, RoundedCornerShape(20.dp)).padding(8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Wide(l.play?.let { it.word("art") ?: it.word("poster") }, 74.dp, 44.dp, if (l.hush) Icons.lock else Icons.film)
        Column(Modifier.weight(1f)) { Txt(if (l.hush) tr("Private title") else l.title.orEmpty(), type.label); l.line?.let { Txt(it, type.small, Modifier.padding(top = 1.dp)) } }
        Round(if (l.going) Icons.pause else Icons.play, if (l.going) tr("Pause") else tr("Play"), ground = Color.Transparent) { r.say("toggle") }
    }
}

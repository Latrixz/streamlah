package com.streamlah

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** The update as it comes down and is put in place: how far, how fast, how long still; Cancel, or Hide for the pill. */
@Composable
fun BoxScope.UpdatePanel(store: Store, slide: Modifier) {
    val u = store.selfUpdate; val type = LocalType.current
    val r = u.coming ?: return
    val first = remember { FocusRequester() }
    store.platform.BackHandler(u.open) { u.hide() }
    LaunchedEffect(u.step) { first.take() }
    Drawer({ u.hide() }, slide, 380.dp, fit = true, modifier = Modifier.padding(bottom = 24.dp), arrangement = Arrangement.Center) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp), Arrangement.spacedBy(10.dp)) {
            val (title, note) = when (u.step) {
                UpdateStep.Down, UpdateStep.Idle -> tr("Downloading Streamlah {1}", r.version) to tr("You can keep using the app while it comes down")
                UpdateStep.Ready -> tr("Getting it ready") to (if (store.platform.updateAsks) tr("Android will ask you to install it") else tr("Streamlah will close and open again by itself"))
                UpdateStep.Asked -> tr("Install Streamlah {1}", r.version) to tr("Android asks you to install it. If its question was closed, install it again")
                UpdateStep.Failed -> tr("The update didn't finish") to null
            }
            Txt(title, type.title.copy(fontSize = 21.sp, lineHeight = 26.sp), maxLines = 3)
            if (note != null) Txt(note, type.body, maxLines = 4)
            when (u.step) {
                UpdateStep.Down, UpdateStep.Idle -> {
                    UpdateBar(u.part, Modifier.padding(top = 10.dp))
                    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (u.part >= 0f) Txt("${(u.part * 100).toInt()}%", type.title.copy(fontSize = 38.sp, lineHeight = 42.sp))
                        if (u.got > 0) Txt(if (u.whole > 0) amountText(u.got, u.whole) else sizeText(u.got), type.label.copy(color = Ink.mute), Modifier.padding(bottom = 6.dp))
                    }
                    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                        Txt(if (u.speed > 0) speedText(u.speed) else "", type.small)
                        if (u.secondsLeft >= 0) Txt(tr("{1} left", clock(u.secondsLeft * 1000)), type.small)
                    }
                }
                UpdateStep.Ready -> UpdateBar(-1f, Modifier.padding(top = 10.dp))
                UpdateStep.Failed -> u.failed?.let {
                    Row(Modifier.fillMaxWidth().padding(top = 6.dp).background(Ink.chili.copy(alpha = .1f), RoundedCornerShape(14.dp)).border(1.dp, Ink.chili.copy(alpha = .35f), RoundedCornerShape(14.dp)).padding(12.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                        Box(Modifier.size(8.dp).background(Ink.chili, RoundedCornerShape(4.dp)))
                        Txt(it, type.label, Modifier.weight(1f), 4)
                    }
                }
                UpdateStep.Asked -> {}
            }
            if (u.step != UpdateStep.Failed) UpdateSteps(u.step, store.platform.updateAsks, Modifier.padding(top = 8.dp))
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), Arrangement.spacedBy(10.dp)) {
                when (u.step) {
                    UpdateStep.Failed -> {
                        UpdateButton(tr("Download page"), false, Modifier.weight(1f)) { u.hide(); store.platform.openPage(r.page) }
                        UpdateButton(tr("Try again"), true, Modifier.weight(1f).focusRequester(first)) { u.install(r) }
                    }
                    UpdateStep.Asked -> {
                        UpdateButton(tr("Later"), false, Modifier.weight(1f)) { u.hide() }
                        UpdateButton(tr("Install"), true, Modifier.weight(1f).focusRequester(first)) { u.hide(); u.install(r) }
                    }
                    // Once it is being put in place it can't be stopped halfway.
                    else -> {
                        if (u.step != UpdateStep.Ready) UpdateButton(tr("Cancel"), false, Modifier.weight(1f), Ink.chili) { u.cancel() }
                        UpdateButton(tr("Hide"), false, Modifier.weight(1f).focusRequester(first)) { u.hide() }
                    }
                }
            }
        }
    }
}

/** Filled as far as it has come; a stripe that runs along where how far isn't known. */
@Composable
private fun UpdateBar(part: Float, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(5.dp)
    Box(modifier.fillMaxWidth().height(10.dp).clip(shape).background(Ink.line, shape)) {
        if (part >= 0f) {
            val shown by animateFloatAsState(part, tween(250))
            Box(Modifier.fillMaxHeight().fillMaxWidth(shown).background(Ink.pandan, shape))
        } else {
            val along by rememberLoop(-.35f, 1f, 1100)
            BoxWithConstraints(Modifier.fillMaxSize()) { Box(Modifier.offset(x = maxWidth * along).fillMaxHeight().width(maxWidth * .35f).background(Ink.pandan, shape)) }
        }
    }
}

/** Download, then Unpack and Restart on a computer, Install where the system asks. */
@Composable
private fun UpdateSteps(step: UpdateStep, asks: Boolean, modifier: Modifier) {
    val type = LocalType.current
    val names = if (asks) listOf(tr("Download"), tr("Install")) else listOf(tr("Download"), tr("Unpack"), tr("Restart"))
    val at = when (step) { UpdateStep.Down, UpdateStep.Idle -> 0; UpdateStep.Ready -> 1; else -> names.size - 1 }
    Row(modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp)) {
        names.forEachIndexed { i, name ->
            Column(Modifier.weight(1f), Arrangement.spacedBy(6.dp)) {
                Box(Modifier.fillMaxWidth().height(3.dp).background(when { i < at -> Color(0xFF5FE3B5); i == at -> Ink.pandan; else -> Ink.line }, RoundedCornerShape(2.dp)))
                Txt(name, type.small.copy(color = if (i == at) Ink.ivory else Ink.mute), maxLines = 2)
            }
        }
    }
}

@Composable
private fun UpdateButton(label: String, main: Boolean, modifier: Modifier, ink: Color = Ink.ivory, onClick: () -> Unit) {
    val type = LocalType.current
    Box(modifier.pressable(14.dp, ring = if (main) Ink.ivory else Ink.pandan, onClick = onClick).background(if (main) Ink.pandan else Ink.line, RoundedCornerShape(14.dp)).padding(vertical = 14.dp, horizontal = 10.dp), Alignment.Center) {
        Txt(label, type.label.copy(color = if (main) Ink.on else ink, fontWeight = if (main) FontWeight.Bold else FontWeight.SemiBold), maxLines = 2)
    }
}

/** The update going on behind the page: how far, in a ring; tapped, its panel again. Over the tabs on a phone, low on the right elsewhere. */
@Composable
fun UpdatePill(store: Store, modifier: Modifier) {
    val u = store.selfUpdate; val type = LocalType.current
    if (u.open || u.away || u.step == UpdateStep.Idle) return
    val r = u.coming ?: return
    val failed = u.step == UpdateStep.Failed
    val text = when (u.step) {
        UpdateStep.Down -> if (u.part >= 0f) tr("Updating · {1}%", (u.part * 100).toInt()) else tr("Downloading the update")
        UpdateStep.Ready -> tr("Getting it ready")
        UpdateStep.Asked -> tr("Install Streamlah {1}", r.version)
        else -> tr("The update didn't finish")
    }
    // Swiped away, it hides while the update goes on (as the card does); a failure or Install brings it back.
    Row(modifier.swipeAway(u.step) { if (u.busy) u.away = true else u.hide() }.pressable(24.dp) { u.open = true }.background(Color(0xF21E2027), RoundedCornerShape(24.dp)).border(1.dp, Color.White.copy(alpha = .14f), RoundedCornerShape(24.dp))
        .padding(start = 8.dp, end = 16.dp, top = 8.dp, bottom = 8.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        val ring = if (failed) Ink.chili else Ink.pandan
        val spin by rememberLoop(0f, 360f, 1200)
        val part = u.part
        Canvas(Modifier.size(28.dp)) {
            val w = 3.dp.toPx(); val inset = w / 2; val box = androidx.compose.ui.geometry.Size(size.width - w, size.height - w)
            drawArc(Color.White.copy(alpha = .14f), 0f, 360f, false, Offset(inset, inset), box, style = Stroke(w))
            if (failed || u.step == UpdateStep.Asked) drawArc(ring, 0f, 360f, false, Offset(inset, inset), box, style = Stroke(w))
            else if (part >= 0f) drawArc(ring, -90f, 360f * part, false, Offset(inset, inset), box, style = Stroke(w, cap = StrokeCap.Round))
            else drawArc(ring, spin - 90f, 90f, false, Offset(inset, inset), box, style = Stroke(w, cap = StrokeCap.Round))
        }
        Txt(text, type.label.copy(color = Color(0xFFF5F1E8)), maxLines = 1)
    }
}

/**
 * A new version, in a card at the top of the tabs' pages: StreamLah and its number, its size and What's new (pressed, its notes),
 * Update (Get it where another app puts it in place: an iPhone), and put away. Once it is taken the same card says how far it
 * has come, its line filling beneath; pressed, the panel with Cancel. Always solid, the theme's own panel: never the picture
 * showing through it. Swiped up or sideways it goes as ✕ does; while it comes down, it is hidden (the download goes on).
 */
@Composable
fun UpdateBanner(store: Store, nav: Nav, modifier: Modifier) {
    val u = store.selfUpdate; val type = LocalType.current
    val r = (if (u.step == UpdateStep.Idle) u.offered else u.coming.takeIf { !u.open && !u.away }) ?: return
    val shape = RoundedCornerShape(20.dp)
    val part = u.part; val failed = u.step == UpdateStep.Failed
    val shown by animateFloatAsState(part.coerceAtLeast(0f), tween(250))
    val byHand = r.url == null && r.sideload != null
    val act = when (u.step) { UpdateStep.Idle -> if (byHand) tr("Get it") else tr("Update"); UpdateStep.Failed -> tr("Try again"); UpdateStep.Asked -> tr("Install"); else -> null }
    // A remote (a TV) can't wander up to it: as it comes with something to do (Update, Try again, Install) it takes the
    // focus, as a friend's invite does; once Update is chosen and goes, the focus goes to its words, the way to Cancel.
    val doIt = remember { FocusRequester() }; val about = remember { FocusRequester() }
    val had = remember { arrayOf<Boolean?>(null) }
    if (store.platform.keys) LaunchedEffect(act != null, r.version) {
        val before = had[0]; had[0] = act != null
        if (act != null) doIt.take() else if (before == true) about.take()
    }
    // A TV asked first what it takes ([updateAsk]): back here after, on Update again or, once it goes, on its words.
    var asked by remember { mutableStateOf(false) }
    if (store.platform.keys) LaunchedEffect(nav.closedSheet) { if (asked) { asked = false; kotlinx.coroutines.delay(60); if (act != null) doIt.take() else about.take() } }
    // Put away while it had the focus: the page has it back.
    fun away() { nav.closedSheet++ }
    fun gone() { when (u.step) { UpdateStep.Idle -> u.offered = null; UpdateStep.Down, UpdateStep.Ready -> u.away = true; else -> u.hide() }; away() }
    Column(modifier.widthIn(max = 560.dp).fillMaxWidth().swipeAway(r.version to u.step, up = true) { gone() }.shadow(16.dp, shape).background(Ink.panel, shape).border(1.dp, Ink.line, shape).clip(shape)) {
        Row(Modifier.fillMaxWidth().padding(start = 10.dp, end = 8.dp, top = 10.dp, bottom = 10.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            // Its mark: how far, in a ring, as the pill has it; the arrow down while it waits to be taken.
            Box(Modifier.size(40.dp).background((if (failed) Ink.chili else Ink.pandan).copy(alpha = .16f), RoundedCornerShape(20.dp)), Alignment.Center) {
                if (part >= 0f) Canvas(Modifier.size(28.dp)) {
                    val w = 3.dp.toPx(); val inset = w / 2; val box = androidx.compose.ui.geometry.Size(size.width - w, size.height - w)
                    drawArc(Ink.line, 0f, 360f, false, Offset(inset, inset), box, style = Stroke(w))
                    drawArc(Ink.pandan, -90f, 360f * shown, false, Offset(inset, inset), box, style = Stroke(w, cap = StrokeCap.Round))
                } else Icon(Icons.download, 20.dp, if (failed) Ink.chili else Ink.pandan)
            }
            // Its words, pressed: its notes before it is taken; after, the panel with how fast and how long, Cancel and the rest.
            Column(Modifier.weight(1f).focusRequester(about).pressable(12.dp) { if (u.step == UpdateStep.Idle) nav.sheet = updateSheet(store, r) else u.open = true }.padding(horizontal = 4.dp, vertical = 2.dp)) {
                val size = r.size.takeIf { it > 0 }?.let(::sizeText)
                Txt(tr("Streamlah {1}", r.version), type.label.copy(color = Ink.ivory, fontWeight = FontWeight.Bold), maxLines = 1)
                if (u.step == UpdateStep.Idle) Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (size != null) Txt("$size  ·  ", type.small.copy(color = Ink.mute), maxLines = 1)
                    Txt(tr("What's new"), type.small.copy(color = Ink.pandan, fontWeight = FontWeight.SemiBold), Modifier.weight(1f, fill = false), maxLines = 1)
                    Icon(Icons.forward, 11.dp, Ink.pandan, Modifier.padding(start = 3.dp))
                } else Txt(when (u.step) {
                    UpdateStep.Down -> if (part >= 0f) tr("Downloading {1}%", (part * 100).toInt()) else tr("Downloading the update")
                    UpdateStep.Ready -> tr("Getting it ready")
                    UpdateStep.Asked -> tr("Android will ask you to install it")
                    else -> tr("The update didn't finish")
                }, type.small.copy(color = if (failed) Ink.chili else Ink.mute), Modifier.padding(top = 2.dp), maxLines = 1)
            }
            if (act != null) Box(Modifier.focusRequester(doIt).pressable(18.dp, ring = Ink.ivory) { if (u.step == UpdateStep.Asked) u.hide(); u.install(r, show = false); asked = nav.sheet != null }.background(Ink.pandan, RoundedCornerShape(18.dp)).padding(horizontal = 16.dp, vertical = 9.dp), Alignment.Center) {
                Txt(act, type.label.copy(color = Ink.on, fontWeight = FontWeight.Bold), maxLines = 1)
            }
            if (u.step == UpdateStep.Idle || failed) Box(Modifier.size(36.dp).pressable(18.dp) { gone() }.semantics { contentDescription = tr("Not now") }, Alignment.Center) { Icon(Icons.close, 18.dp, Ink.mute) }
        }
        // How far it has come, along its foot; running along while that can't be told.
        if (u.step == UpdateStep.Down || u.step == UpdateStep.Ready) Box(Modifier.fillMaxWidth().height(3.dp).background(Ink.line)) {
            if (part >= 0f) Box(Modifier.fillMaxHeight().fillMaxWidth(shown).background(Ink.pandan))
            else { val along by rememberLoop(-.35f, 1f, 1100)
                BoxWithConstraints(Modifier.fillMaxSize()) { Box(Modifier.offset(x = maxWidth * along).fillMaxHeight().width(maxWidth * .35f).background(Ink.pandan)) } }
        }
    }
}

/**
 * An iPhone's update, put in place by the app StreamLah was installed with (SideStore, AltStore, Sideloadly, LiveContainer):
 * what to do, in three steps, and its .ipa to download (Safari's download, opened from there in that app).
 */
@Composable
fun BoxScope.SideloadPanel(store: Store, r: Release, slide: Modifier) {
    val u = store.selfUpdate; val type = LocalType.current
    val first = remember { FocusRequester() }
    fun close() { u.sideloading = null; NavHolder.nav?.let { it.closedSheet++ } }
    store.platform.BackHandler(true) { close() }
    LaunchedEffect(Unit) { first.take() }
    Drawer({ close() }, slide, 400.dp, fit = true, modifier = Modifier.padding(bottom = 24.dp)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp), Arrangement.spacedBy(6.dp)) {
            Txt(tr("Install Streamlah {1}", r.version), type.title.copy(fontSize = 21.sp, lineHeight = 26.sp), maxLines = 3)
            Txt(tr("An iPhone can't update an app installed this way by itself. It takes a minute:"), type.body.copy(color = Ink.mute), maxLines = 4)
            val name = r.sideload?.substringAfterLast('/')
            val size = r.size.takeIf { it > 0 }?.let(::sizeText)
            SideloadStep(1, tr("Download the new .ipa"), listOfNotNull(name, size).joinToString("  ·  ").takeIf { it.isNotEmpty() })
            SideloadStep(2, tr("Open it with the app you installed Streamlah with"), "SideStore, AltStore, Sideloadly, LiveContainer")
            SideloadStep(3, tr("Install it over this one"), tr("Your lists and settings stay"))
            Row(Modifier.fillMaxWidth().padding(top = 16.dp), Arrangement.spacedBy(10.dp)) {
                Button(tr("What's new"), null, Look.Plain, Modifier.weight(1f)) { u.sideloading = null; NavHolder.nav?.sheet = updateSheet(store, r) }
                Button(tr("Download .ipa"), null, Look.Primary, Modifier.weight(1f).focusRequester(first)) { r.sideload?.let { store.platform.openPage(it) }; u.offered = null; close() }
            }
        }
    }
}

@Composable
private fun SideloadStep(n: Int, what: String, note: String?) {
    val type = LocalType.current
    Row(Modifier.fillMaxWidth().padding(top = 10.dp), Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(26.dp).background(Ink.pandan.copy(alpha = .16f), RoundedCornerShape(13.dp)), Alignment.Center) { Txt(n.toString(), type.small.copy(color = Ink.pandan, fontWeight = FontWeight.Bold)) }
        Column(Modifier.weight(1f)) {
            Txt(what, type.label.copy(color = Ink.ivory), maxLines = 3)
            if (note != null) Txt(note, type.small.copy(color = Ink.mute), Modifier.padding(top = 2.dp), maxLines = 2)
        }
    }
}

/** Before a TV's update: that Streamlah won't open while Android installs it, and for how long; [go] on with it. Not now leaves it offered. */
internal fun updateAsk(r: Release, go: () -> Unit) = Sheet(tr("Install Streamlah {1}", r.version),
    tr("When you accept Android's question, Streamlah closes and won't open until Android is done, which can take up to 5 minutes. Leave the TV on, then open it again."),
    listOf(tr("Update") to go, tr("Not now") to {}))

/** Before a TV's app is installed again to be compiled: that it won't open meanwhile, and for how long (two and a half minutes on the projector, the TV's own list of what to compile being short: tools/tv-profile.py). */
private fun fasterSheet(store: Store, nav: Nav) = Sheet(tr("Make Streamlah faster on this TV"),
    tr("Streamlah will close and won't open until Android is done, which can take up to 5 minutes. Leave the TV on, then open it again."),
    listOf(tr("Start") to { store.makeFaster(); nav.closedSheet++ }, tr("Not now") to {}))

/** Where a TV keeps the version it was asked about being made faster, and put it off ([Store.fasterNotNow]): this device's own, never synced. */
internal const val FASTER_ASKED = "faster-asked.txt"

/**
 * A TV running uncompiled ([Store.slowHere]), in a bar as its update's: Make it faster installs the app again over itself with its
 * profile, Android asking first, so it is compiled as it installs; lists and settings stay. Not while an update is offered or coming
 * (that update brings its profile). Taking the focus as it comes, as the update's bar does.
 *
 * What to expect is asked first: Android lets nothing of the app run until it is done (6 and a half minutes on the owner's projector,
 * who took it for broken: "it closes and I cannot open it"), so nothing can be said then. Not now there leaves the bar; its ✕ puts it off.
 */
@Composable
fun FasterBanner(store: Store, nav: Nav, modifier: Modifier) {
    val u = store.selfUpdate; val type = LocalType.current
    if (!store.slowHere || u.offered != null || u.coming != null) return
    val shape = RoundedCornerShape(20.dp)
    val doIt = remember { FocusRequester() }
    if (store.platform.keys) LaunchedEffect(Unit) { doIt.take() }
    // Asked and left: back on the button, once the page beneath has done with the focus.
    var asked by remember { mutableStateOf(false) }
    if (store.platform.keys) LaunchedEffect(nav.closedSheet) { if (asked) { asked = false; kotlinx.coroutines.delay(60); doIt.take() } }
    Row(modifier.widthIn(max = 640.dp).fillMaxWidth().shadow(16.dp, shape).background(Ink.panel, shape).border(1.dp, Ink.line, shape).clip(shape)
        .padding(start = 10.dp, end = 8.dp, top = 10.dp, bottom = 10.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Box(Modifier.size(40.dp).background(Ink.pandan.copy(alpha = .16f), RoundedCornerShape(20.dp)), Alignment.Center) { Icon(Icons.sparkle, 20.dp, Ink.pandan) }
        Column(Modifier.weight(1f).padding(horizontal = 4.dp, vertical = 2.dp)) {
            Txt(tr("Make Streamlah faster on this TV"), type.label.copy(color = Ink.ivory, fontWeight = FontWeight.Bold), maxLines = 1)
            Txt(tr("It closes for a few minutes while Android readies it. Your lists and settings stay."), type.small.copy(color = Ink.mute), Modifier.padding(top = 2.dp), maxLines = 3)
        }
        Box(Modifier.focusRequester(doIt).pressable(18.dp, ring = Ink.ivory) { asked = true; nav.sheet = fasterSheet(store, nav) }.background(Ink.pandan, RoundedCornerShape(18.dp)).padding(horizontal = 16.dp, vertical = 9.dp), Alignment.Center) {
            Txt(tr("Make it faster"), type.label.copy(color = Ink.on, fontWeight = FontWeight.Bold), maxLines = 1)
        }
        Box(Modifier.size(36.dp).pressable(18.dp) { store.fasterNotNow(); nav.closedSheet++ }.semantics { contentDescription = tr("Not now") }, Alignment.Center) { Icon(Icons.close, 18.dp, Ink.mute) }
    }
}

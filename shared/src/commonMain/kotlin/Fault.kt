package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/**
 * What stopped the app's window on a computer, shown in StreamLah's own page rather than Java's box (a bare class name, in
 * English, and OK closed the app): [Updated] where one of StreamLah's own parts is gone because its files changed while it was
 * open (an update, a reinstall, a new build of a checkout), which a restart mends and is no fault to send; else [Wrong].
 */
enum class FaultKind { Wrong, Updated }

class Fault(val kind: FaultKind, val report: String)

/** [e]'s kind: [FaultKind.Updated] where a class of StreamLah's own couldn't be found (NoClassDefFoundError, ClassNotFoundException). */
fun faultKind(e: Throwable): FaultKind =
    if (generateSequence(e) { it.cause }.take(8).any { c -> c::class.simpleName in setOf("NoClassDefFoundError", "ClassNotFoundException") && c.message.orEmpty().replace('/', '.').contains("com.streamlah.") }) FaultKind.Updated
    else FaultKind.Wrong

/**
 * The report to send: [about] (version and system), then each error and what caused it, with the app's own lines of where it was
 * (Compose's and Java's own left out, as are coroutines' notes). Nothing of the person's: no titles, addresses or names.
 */
fun faultReport(e: Throwable, about: String): String = buildString {
    appendLine(about)
    e.stackTraceToString().lines().filter { l ->
        val t = l.trimStart()
        t.isNotEmpty() && !t.startsWith("...") && !t.startsWith("Suppressed:") && (!t.startsWith("at ") || "com.streamlah." in t)
    }.take(40).forEach { appendLine(it.take(300)) }
}.trimEnd()

/** The window made anew after a page failed as it was drawn: said, and a press on it copies the report. */
fun tellRecovered(store: Store, report: String) =
    store.tell(tr("That page couldn't open, so Streamlah went back to the start. Press here to copy the report.")) { store.notice = if (store.platform.copy(report)) tr("Copied") else tr("It couldn't be copied") }

/** The page itself, in the window in place of the app, with [store]'s look and letters. */
@Composable
fun FaultScreen(store: Store, fault: Fault, restart: () -> Unit, close: () -> Unit) {
    CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(store.platform.hasWindow, store.prefs.letters)) {
        FaultPage(fault, restart, close, copy = { store.platform.copy(fault.report) }, save = { done ->
            store.scope.launch { val text = fault.report + "\n\n" + store.platform.logText(); if (!store.platform.saveFile("Streamlah-log-${store.platform.todayAt()}.txt", text, onSaved = done)) done() }
        })
    }
}

/**
 * What went wrong, plainly, in the app's look: Restart StreamLah (the focus on it, so Enter or OK presses it); where it was a
 * fault, Copy report and Save logs, and the report folded beneath; where StreamLah was updated while open, Close.
 * A keyboard's or a remote's arrows go between the buttons; Arabic is laid out from the right.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FaultPage(fault: Fault, restart: () -> Unit, close: () -> Unit, copy: () -> Boolean, save: (done: () -> Unit) -> Unit) {
    val type = LocalType.current
    val updated = fault.kind == FaultKind.Updated
    val tone = if (updated) Ink.pandan else Ink.chili
    var said by remember { mutableStateOf<String?>(null) }
    var open by remember { mutableStateOf(false) }
    val first = remember { FocusRequester() }
    val moves = LocalFocusManager.current
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    CompositionLocalProvider(LocalLayoutDirection provides if (Lang.rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
        Box(Modifier.fillMaxSize().background(Ink.base).drawBehind { drawRect(Brush.radialGradient(listOf(tone.copy(alpha = .10f), Color.Transparent), center = androidx.compose.ui.geometry.Offset(size.width / 2, 0f), radius = size.width * .45f)) }
            .onPreviewKeyEvent { k ->
                if (k.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val d = when (k.key) { Key.DirectionLeft -> FocusDirection.Left; Key.DirectionRight -> FocusDirection.Right; Key.DirectionUp -> FocusDirection.Up; Key.DirectionDown -> FocusDirection.Down; else -> null }
                if (d != null) { moves.moveFocus(d); true } else false
            }.testTag("fault"), Alignment.Center) {
            Column(Modifier.widthIn(max = 580.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 32.dp, vertical = 40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.size(64.dp).background(tone.copy(alpha = .14f), RoundedCornerShape(20.dp)).border(1.dp, tone.copy(alpha = .35f), RoundedCornerShape(20.dp)), Alignment.Center) {
                    Icon(if (updated) Icons.refresh else Icons.info, 28.dp, tone)
                }
                Spacer(Modifier.height(18.dp))
                Txt(if (updated) tr("Streamlah was updated while it was open") else tr("Something went wrong"), type.title.copy(textAlign = TextAlign.Center), maxLines = 3)
                Spacer(Modifier.height(10.dp))
                Txt(
                    if (updated) tr("Its files changed while it was open (an update, a reinstall or a new build), so a part it needed is gone. Nothing of yours was lost: restart it to open the new one.")
                    else tr("Streamlah ran into a problem it can't carry on from. Your lists, profiles and downloads are safe. Restart it to pick up where you were."),
                    type.body.copy(fontSize = 15.sp, lineHeight = 22.sp, textAlign = TextAlign.Center), maxLines = 8,
                )
                Spacer(Modifier.height(24.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(tr("Restart Streamlah"), Icons.refresh, Look.Primary, Modifier.focusRequester(first).testTag("restart")) { restart() }
                    if (updated) Button(tr("Close"), modifier = Modifier.testTag("close")) { close() }
                    else {
                        Button(tr("Copy report"), Icons.copy, modifier = Modifier.testTag("copy")) { said = if (copy()) tr("Copied") else tr("It couldn't be copied") }
                        Button(tr("Save the log"), Icons.download, modifier = Modifier.testTag("save")) { save { said = tr("Log saved") } }
                    }
                }
                said?.let { s ->
                    LaunchedEffect(s) { kotlinx.coroutines.delay(3500); if (said == s) said = null }
                    Spacer(Modifier.height(12.dp)); Txt(s, type.small.copy(color = Ink.pandan), maxLines = 2)
                }
                if (!updated) {
                    Spacer(Modifier.height(22.dp))
                    Column(Modifier.fillMaxWidth().background(Ink.raised, RoundedCornerShape(14.dp)).border(1.dp, Ink.line, RoundedCornerShape(14.dp))) {
                        Row(Modifier.fillMaxWidth().pressable(14.dp) { open = !open }.padding(horizontal = 14.dp, vertical = 12.dp).testTag("report"), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                            Txt(tr("What went wrong"), type.small, Modifier.weight(1f))
                            Icon(Icons.down, 14.dp, Ink.mute, Modifier.then(if (open) Modifier.graphicsRotated() else Modifier))
                        }
                        // The report is the app's own words for its makers: not translated, and left to right whatever the language.
                        if (open) CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                            Txt(fault.report, type.small.copy(fontFamily = FontFamily.Monospace, fontSize = 11.5.sp, lineHeight = 17.sp, color = Ink.ivory.copy(alpha = .8f)), Modifier.padding(start = 14.dp, end = 14.dp, bottom = 12.dp).testTag("report-text"), maxLines = 14)
                        }
                    }
                }
            }
        }
    }
}

private fun Modifier.graphicsRotated() = this.then(Modifier.graphicsLayer { rotationZ = 180f })

package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

private val Amber = Color(0xFFFFB14A)

/**
 * Settings › Services › On this device: the models that translate here, offline (the board on-device-translator.html). Each says
 * how it fits this device (from its memory), its size, speed and quality; downloaded, it is used or deleted. A download says
 * how far it is and what it waits for: Wi-Fi, room (with Manage downloads), or a file found damaged.
 */
@Composable
fun ModelsPage(nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val m = store.models
    val p = store.prefs
    val first = remember { FocusRequester() }
    val edge = if (wide) 28.dp else 20.dp
    FirstFocus(first)
    Box(Modifier.fillMaxSize().ground(), Alignment.TopCenter) {
        Margins(150.dp, 70.dp) { val middle = centred(780.dp, edge); val barred = rememberLazyListState(); SeeksFound(nav, barred); LazyColumn(Modifier.fillMaxSize().then(middle.modifier).focusGroup().scrollBar(barred), barred, contentPadding = PaddingValues(middle.side, 28.dp + barHeight(), middle.side, 120.dp)) { grouped(10.dp) {
            item { SettingHead(Part.Models, nav, Part.Models.about + (if (m.memory > 0) ". " + tr("This device has {1} GB of memory", m.memory) else ""), Modifier.padding(bottom = 6.dp)) }
            if (!m.runs) {
                // Too little memory for the smallest (a 1 GB TV): what translates here instead.
                item { StatusCard(tr("Not on this device"), tr("This device has too little memory for a model. Google Translate, or your own AI on a computer, translates here"), Health.Off) }
                item(contentType = SettingRow) { Pick(tr("Google Translate"), p.translator == "", note = tr("Free, without an account"), modifier = Modifier.focusRequester(first)) { store.setPrefs { it.copy(translator = "") } } }
                item(contentType = SettingRow) { Pick(tr("Your own AI"), p.translator == "ai", note = tr("Ollama, LM Studio, DeepSeek, OpenRouter or OpenAI. With your key, or none on your own computer")) { nav.openSetting(Part.Services) } }
                return@grouped
            }
            heading(tr("Models"))
            for ((i, x) in DeviceModel.entries.withIndex()) item(key = x.id) {
                ModelCard(x, nav, if (i == 0) Modifier.focusRequester(first) else Modifier) { overMobile -> askThenDownload(store, nav, x, overMobile) }
            }
            item {
                val free = store.platform.freeBytes(m.path(DeviceModel.Small).substringBeforeLast('/'))
                Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp), Arrangement.SpaceBetween) {
                    if (free >= 0) Txt(tr("Free on this device: {1}", sizeText(free)), settingNote(type), maxLines = 1)
                    if (p.downloadWifi && store.platform.hasMobile) Txt(tr("Only over Wi-Fi"), settingNote(type), maxLines = 1)
                }
            }
            aside(tr("Qwen3 by Alibaba, Apache 2.0, downloaded from Hugging Face, else ModelScope. A model stays on this device: choosing On this device syncs, and each device downloads its own."), top = 6.dp)
        } } }
    }
}

/** Download pressed: over mobile data, asked once first with its size, as a model is a few GB. */
internal fun askThenDownload(store: Store, nav: Nav, x: DeviceModel, overMobile: Boolean) {
    if (overMobile || !store.platform.metered) { store.models.download(x, overMobile); return }
    nav.sheet = Sheet(tr("Download over mobile data?"), tr("{1} is {2}. On Wi-Fi it costs nothing; over mobile data it counts against your plan.", x.label, sizeText(x.bytes)),
        listOf(tr("Wait for Wi-Fi") to { store.models.download(x, false) }, tr("Download now ({1})", sizeText(x.bytes)) to { store.models.download(x, true) }))
}

@Composable
private fun ModelCard(x: DeviceModel, nav: Nav, modifier: Modifier, download: (Boolean) -> Unit) {
    val store = LocalStore.current; val type = LocalType.current
    val m = store.models
    val fit = m.fit(x)
    val here = x in m.here
    val f = m.fetching[x]
    val using = here && m.inUse == x && store.prefs.translator == DEVICE
    val roomy = here || f != null || m.roomFor(x)
    val shape = RoundedCornerShape(16.dp)
    val lit = fit == ModelFit.Best && fit != ModelFit.TooBig
    Column(Modifier.fillMaxWidth().background(Ink.raised, shape).border(1.dp, if (using || lit) Ink.pandan.copy(alpha = .45f) else Ink.line, shape).padding(14.dp), Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Txt(x.label, settingName(type).copy(fontWeight = FontWeight.Bold), Modifier.weight(1f), 1)
            val badge = when {
                fit == ModelFit.TooBig -> tr("Too big here")
                !roomy -> tr("Not enough space")
                fit == ModelFit.Best -> tr("Best for this device")
                fit == ModelFit.Slower -> tr("Slower here")
                else -> null
            }
            if (badge != null) Badge(badge, fit == ModelFit.Best && roomy)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Txt(sizeText(x.bytes), type.small.copy(color = Ink.ivory, fontWeight = FontWeight.SemiBold), maxLines = 1)
            Dots(tr("Speed"), x.speed); Dots(tr("Quality"), x.quality)
        }
        val off = fit == ModelFit.TooBig
        when {
            off -> Txt(tr("Needs {1} GB of memory; this device has {2} GB", x.memory, m.memory), settingNote(type), maxLines = 2)
            here -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (using) ValuePill(tr("In use"), true, modifier) else Button(tr("Use it"), Icons.check, Look.Primary, modifier) { m.use(x) }
                Spacer(Modifier.weight(1f))
                Button(tr("Delete"), Icons.bin, Look.Danger) {
                    nav.sheet = Sheet(tr("Delete {1}?", x.label), tr("It frees {1}. It can be downloaded again.", sizeText(x.bytes)), listOf(tr("Keep it") to {}, tr("Delete") to { m.delete(x) }))
                }
            }
            f != null -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val part = (f.got.toFloat() / x.bytes).coerceIn(0f, 1f)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.weight(1f).height(6.dp).background(Ink.line, RoundedCornerShape(3.dp))) {
                        Box(Modifier.fillMaxHeight().fillMaxWidth(part).background(if (f.why == ModelWhy.Room) Ink.chili else if (f.why != null) Ink.mute else Ink.pandan, RoundedCornerShape(3.dp)))
                    }
                    Txt(if (f.checking) tr("Checking the file") else tr("{1} of {2}", sizeText(f.got), sizeText(x.bytes)), type.small, maxLines = 1)
                }
                when (f.why) {
                    ModelWhy.Wifi -> Told(tr("Waiting for Wi-Fi"), false)
                    ModelWhy.Room -> { val (need, free) = m.room(x); Told(tr("There is no room left") + ". " + tr("Needs {1} free; this device has {2}", sizeText(need), sizeText(free.coerceAtLeast(0))) + ". " + tr("What is downloaded is kept: make room and it goes on"), true) }
                    ModelWhy.Damaged -> Told(tr("The file was damaged on the way. Download it again"), true)
                    ModelWhy.Failed -> Told(tr("It couldn't be downloaded. Try again"), true)
                    else -> {}
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    when (f.why) {
                        null -> if (!f.checking) Button(tr("Pause"), Icons.pause, Look.Plain, modifier) { m.pause(x) }
                        ModelWhy.Wifi -> Button(tr("Use mobile data"), Icons.download, Look.Primary, modifier) { m.useMobile(x) }
                        ModelWhy.Room -> { Button(tr("Go on"), Icons.download, Look.Primary, modifier) { download(false) }; Button(tr("Manage downloads"), Icons.folder, Look.Plain) { nav.push(Screen.Setting(Part.Downloads)) } }
                        ModelWhy.Paused -> Button(tr("Go on"), Icons.download, Look.Primary, modifier) { download(false) }
                        ModelWhy.Damaged, ModelWhy.Failed -> Button(tr("Try again"), Icons.refresh, Look.Primary, modifier) { download(false) }
                    }
                    if (!f.checking) Button(tr("Stop"), Icons.close, Look.Quiet) { m.stop(x) }
                }
            }
            !roomy -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val (need, free) = m.room(x)
                Told(tr("Needs {1} free; this device has {2}", sizeText(need), sizeText(free.coerceAtLeast(0))), false)
                Button(tr("Manage downloads"), Icons.folder, Look.Primary, modifier) { nav.push(Screen.Setting(Part.Downloads)) }
            }
            else -> Row(verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.weight(1f))
                Button(tr("Download"), Icons.download, Look.Primary, modifier) { download(false) }
            }
        }
    }
}

@Composable
private fun Badge(text: String, lit: Boolean) =
    Box(Modifier.background(if (lit) Ink.pandan.copy(alpha = .14f) else Ink.lineAt(.6f), RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 3.dp)) {
        Txt(text, LocalType.current.small.copy(color = if (lit) Ink.pandan else Ink.mute, fontWeight = FontWeight.Bold), maxLines = 1)
    }

/** Speed or quality as three dots, those it has lit. */
@Composable
private fun Dots(name: String, n: Int) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
    Txt(name, LocalType.current.small, maxLines = 1)
    repeat(3) { i -> Box(Modifier.size(7.dp).background(if (i < n) Ink.pandan else Ink.line, RoundedCornerShape(50))) }
}

/** What a download waits for (amber), or why it stopped (red). */
@Composable
private fun Told(text: String, wrong: Boolean) {
    val c = if (wrong) Ink.chili else Amber
    Box(Modifier.fillMaxWidth().background(c.copy(alpha = .10f), RoundedCornerShape(12.dp)).border(1.dp, c.copy(alpha = .3f), RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 10.dp)) {
        Txt(text, LocalType.current.small.copy(color = c), maxLines = 5)
    }
}

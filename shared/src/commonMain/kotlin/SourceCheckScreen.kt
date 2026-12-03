package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** Each source tried in turn: its home page, a title on it, and that title's links. */
@Composable
fun SourceCheckScreen(nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val edge = if (wide) 28.dp else 20.dp
    val scope = rememberCoroutineScope()
    val first = remember { FocusRequester() }
    if (store.platform.keys) LaunchedEffect(Unit) { first.take() }
    LaunchedEffect(Unit) { store.readChecks() }
    val sources = store.checkable
    val checks = store.checks
    val running = sources.any { checks[it.id]?.running == true }
    fun count(h: Store.Health) = sources.count { (checks[it.id]?.health ?: Store.Health.Unchecked) == h && checks[it.id]?.running != true }
    Column(Modifier.fillMaxSize().background(Ink.base).clearOfTop()) {
        Row(Modifier.fillMaxWidth().padding(start = edge, end = edge, top = 24.dp, bottom = 6.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
            BackKey(nav)
            Column(Modifier.weight(1f)) {
                Txt(tr("Check sources"), type.title)
                Txt(tr("Each source's home page, a title on it, and that title's links"), type.small, Modifier.padding(top = 3.dp), 2)
            }
            if (running) Busy() else Button(tr("Check all"), null, Look.Primary, Modifier.focusRequester(first)) { scope.launch { store.checkAll() } }
        }
        // How they stand, at a glance.
        Row(Modifier.padding(start = edge, end = edge, bottom = 8.dp), Arrangement.spacedBy(18.dp)) {
            for ((h, label) in listOf(Store.Health.Working to tr("Working"), Store.Health.Partly to tr("Partly working"), Store.Health.Broken to tr("Not working"), Store.Health.Unchecked to tr("Not checked"))) {
                Row(verticalAlignment = Alignment.CenterVertically) { Dot(h); Txt("$label ${count(h)}", type.small, Modifier.padding(start = 6.dp)) }
            }
        }
        val off = kotlin.math.abs(store.clockOffMinutes)
        if (off >= 5) Txt(tr("This device's clock is {1} minutes off, so some sources won't load. Set its time.", off), type.body,
            Modifier.padding(start = edge, end = edge, bottom = 8.dp).background(Ink.raised, RoundedCornerShape(12.dp)).padding(12.dp), 3)
        Margins(70.dp, 70.dp) { LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(edge, 8.dp, edge, 100.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (sources.isEmpty()) item { Txt(tr("Add extensions first, then check them here."), type.body, maxLines = 2) }
            items(sources, key = { it.id }) { s ->
                val c = checks[s.id]
                Row(Modifier.fillMaxWidth().pressable(14.dp) { if (c?.running != true) scope.launch { store.checkSource(s, alone = true) } }
                    .background(Ink.raised, RoundedCornerShape(14.dp)).padding(14.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                    Logo(s.iconUrl, s.name, 40.dp)
                    Column(Modifier.weight(1f)) {
                        Txt(s.name, type.label)
                        Txt(c?.note ?: tr("Press to check it"), type.small, Modifier.padding(top = 2.dp), 2)
                        if (c != null && !c.running && c.at > 0) Txt(tr("Checked {1}", ago(store.platform.now() - c.at)), type.small, Modifier.padding(top = 2.dp))
                    }
                    if (c?.running == true) Busy()
                    else {
                        if (c != null && c.ms > 0) Txt(tr("{1} s", ((c.ms + 500) / 1000).toInt()), type.small)
                        Dot(c?.health ?: Store.Health.Unchecked)
                    }
                }
            }
        } }
    }
}

@Composable
private fun Dot(h: Store.Health) {
    val colour = when (h) {
        Store.Health.Working -> Color(0xFF3DBA6B)
        Store.Health.Partly -> Color(0xFFE5A50A)
        Store.Health.Broken -> Color(0xFFE5484D)
        Store.Health.Unchecked -> Ink.mute
    }
    Box(Modifier.size(12.dp).background(colour, CircleShape))
}

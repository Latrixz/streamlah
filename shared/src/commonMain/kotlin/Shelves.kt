package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/**
 * A Stremio add-on's rows on Home, or a group's ([ADDON_GROUP]): each moved up or down, shown or hidden. A group's page also
 * has the add-ons in it, each in or out at once, and it is renamed or deleted there.
 */
@Composable
fun ShelvesScreen(s: Screen.Shelves, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val group = if (s.key.startsWith(ADDON_GROUP)) store.prefs.addonGroups.firstOrNull { it.id == s.key.removePrefix(ADDON_GROUP) } ?: return LaunchedEffect(Unit) { nav.leave(s) } else null
    val addon = if (group == null) store.saved.addons.firstOrNull { it.base == s.key } ?: return LaunchedEffect(Unit) { nav.leave(s) } else null
    val edge = if (wide) 56.dp else 20.dp
    val first = remember { FocusRequester() }
    if (store.platform.keys) LaunchedEffect(Unit) { first.take() }
    val all = store.shelves(s.key, true)
    val hidden = store.prefs.catalogs[s.key]?.hidden.orEmpty()
    val shown = all.count { it.key !in hidden }
    // An add-on that is in a group shows there, not on its own.
    val inGroups = if (addon != null) store.prefs.addonGroups.filter { addon.base in it.addons } else emptyList()
    fun deleting() { val g = group ?: return; nav.sheet = Sheet(tr("Delete {1}?", g.name), tr("Only the group goes. Its add-ons stay, each on Home on its own again."), listOf(tr("Keep it") to {}, tr("Delete it") to { nav.pop(); store.deleteAddonGroup(g.id) })) }
    @Composable fun buttons() {
        if (group != null) {
            Button(tr("Rename"), modifier = Modifier.focusRequester(first)) { nav.naming = Naming(group.id, addons = true) }
            Button(tr("Delete"), look = Look.Quiet) { deleting() }
        }
        if (s.key in store.prefs.catalogs) Button(tr("As the add-ons give them"), look = Look.Quiet, modifier = if (group == null) Modifier.focusRequester(first) else Modifier) { store.resetShelves(s.key) }
    }
    Column(Modifier.fillMaxSize().ground().clearOfTop()) {
        Row(Modifier.fillMaxWidth().padding(start = edge, end = edge, top = 24.dp, bottom = 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            BackKey(nav)
            Column(Modifier.weight(1f)) {
                Txt(group?.name ?: addon!!.name, type.title)
                Txt(tr("{1} of {2} rows shown", shown, all.size), type.small, Modifier.padding(top = 3.dp))
            }
            if (wide) buttons()
        }
        if (!wide) Row(Modifier.padding(start = edge, end = edge, bottom = 6.dp).horizontalScroll(rememberScrollState()), Arrangement.spacedBy(10.dp)) { buttons() }
        Margins(70.dp, 70.dp) { val barred = rememberLazyListState(); LazyColumn(Modifier.weight(1f).fillMaxWidth().scrollBar(barred), barred, contentPadding = PaddingValues(edge, 8.dp, edge, 100.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (group != null) {
                item(key = " in") { Txt(tr("Add-ons in it"), type.row, Modifier.padding(top = 4.dp)) }
                val can = store.saved.addons.filter { a -> a.catalogs.any { !it.needs } }
                if (can.isEmpty()) item(key = " none") { Txt(tr("No add-on here has rows for Home yet. Add one under Stremio."), type.body, maxLines = 3) }
                items(can, key = { "a " + it.base }) { a ->
                    val on = a.base in group.addons
                    Row(Modifier.widthIn(max = 760.dp).fillMaxWidth().pressable(14.dp) { store.toggleInGroup(group.id, a.base) }.background(Ink.raised, RoundedCornerShape(14.dp)).padding(14.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                        Box(if (a.off) Modifier.alpha(.4f) else Modifier) { Logo(a.logo, a.name, 40.dp) }
                        Column(Modifier.weight(1f)) {
                            Txt(a.name, type.label)
                            Txt(listOfNotNull(if (a.off) tr("Off") else null, counted(a.catalogs.count { !it.needs }, "catalog")).joinToString("  ·  "), type.small, Modifier.padding(top = 2.dp))
                        }
                        Box(Modifier.size(24.dp).then(if (on) Modifier.background(Ink.pandan, RoundedCornerShape(7.dp)) else Modifier.background(Ink.base, RoundedCornerShape(7.dp))), Alignment.Center) { if (on) Icon(Icons.check, 15.dp, Ink.on) }
                    }
                }
            } else if (inGroups.isNotEmpty()) item(key = " grouped") {
                Txt(tr("On Home in {1}: its rows there are arranged on that group's page.", inGroups.joinToString(", ") { it.name }), type.small, Modifier.padding(bottom = 4.dp), 3)
            }
            item(key = " rows") { Txt(tr("Rows on Home"), type.row, Modifier.padding(top = 10.dp)) }
            if (all.isEmpty() && group != null) item(key = " no rows") { Txt(tr("Put add-ons in it, and their rows show here."), type.body, maxLines = 3) }
            itemsIndexed(all, key = { _, sh -> sh.key }) { i, sh ->
                val on = sh.key !in hidden
                Row(Modifier.widthIn(max = 760.dp).fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    Row(Modifier.weight(1f).pressable(14.dp) { store.hideShelf(s.key, sh.key, on) }.background(Ink.raised, RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).then(if (on) Modifier else Modifier.alpha(.55f))) {
                            Txt(said(sh.name), type.label, maxLines = 2)
                            val kind = when (sh.catalog.type) { "movie" -> tr("Films"); "series" -> tr("Series"); "anime" -> tr("Anime"); "tv", "channel" -> tr("Live TV"); else -> said(sh.catalog.type) }
                            Txt(listOfNotNull(if (group != null) sh.addon.name else null, kind).joinToString("  ·  "), type.small, Modifier.padding(top = 2.dp))
                        }
                        Toggle(on)
                    }
                    // Up and down: before or after the one next to it.
                    for ((by, what) in listOf(-1 to tr("Move up"), 1 to tr("Move down"))) {
                        val can = (i + by) in all.indices
                        Box(Modifier.then(if (can) Modifier.pressable(20.dp) { store.moveShelf(s.key, sh.key, by) } else Modifier)
                            .semantics { contentDescription = what }.size(40.dp).background(Ink.raised, CircleShape), Alignment.Center) {
                            Icon(Icons.down, 16.dp, if (can) Ink.ivory else Ink.mute.copy(alpha = .35f), if (by < 0) Modifier.graphicsLayer { rotationZ = 180f } else Modifier)
                        }
                    }
                }
            }
        } }
    }
}

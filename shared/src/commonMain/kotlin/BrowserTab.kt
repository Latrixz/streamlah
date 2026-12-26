package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** A site on the Browser's start: pinned there, or a page opened lately. */
@Serializable @Immutable data class SitePin(val url: String, val name: String = "", /** A bookmark's: the page's own picture, as it gives it for sharing. */ val pic: String? = null)

/** Where the Browser's box searches: the words go into [find]; [hints] answers what is typed with suggestions (OpenSearch's form). */
enum class Engine(val id: String, val shown: String, private val find: String, private val hints: String?) {
    Google("google", "Google", "https://www.google.com/search?q=%s", "https://suggestqueries.google.com/complete/search?client=firefox&q=%s"),
    DuckDuckGo("duckduckgo", "DuckDuckGo", "https://duckduckgo.com/?q=%s", "https://duckduckgo.com/ac/?type=list&q=%s"),
    Bing("bing", "Bing", "https://www.bing.com/search?q=%s", "https://api.bing.com/osjson.aspx?query=%s"),
    Brave("brave", "Brave Search", "https://search.brave.com/search?q=%s", "https://search.brave.com/api/suggest?q=%s");
    fun query(q: String) = find.replace("%s", queryWord(q))
    fun hintsOf(q: String) = hints?.replace("%s", queryWord(q))
}

/** The engine chosen; Google where none (or one's own) is. */
val Prefs.engine get() = Engine.entries.firstOrNull { it.id == browser.engine } ?: Engine.Google
/** One's own engine is used: an address with %s in it. */
val Prefs.ownEngine get() = browser.engine == "own" && "%s" in browser.own && websiteAddress(browser.own.replace("%s", "x")) != null
/** The engine's name, as Settings and the box say it. */
fun Prefs.engineName() = if (ownEngine) hostIn(browser.own)?.removePrefix("www.") ?: tr("Your own") else engine.shown

/** Words as they go into an address. */
fun queryWord(x: String) = x.encodeToByteArray().joinToString("") { b -> val c = b.toInt() and 0xff; if (c < 128 && (c.toChar().isLetterOrDigit() || c.toChar() in "-_.~")) c.toChar().toString() else if (c == 32) "+" else "%" + c.toString(16).uppercase().padStart(2, '0') }

/** Where what was typed in the Browser's box goes: an address to itself, words to the engine. */
fun browserGoes(input: String, p: Prefs): String? {
    val t = input.trim().ifEmpty { return null }
    if (looksLikeLink(t)) websiteAddress(t)?.let { return it }
    return if (p.ownEngine) p.browser.own.replace("%s", queryWord(t)) else p.engine.query(t)
}

/** The engine's suggestions for [q] (OpenSearch's form: the words, then a list of them); none where it has none or isn't reached. */
suspend fun browserHints(platform: Platform, p: Prefs, q: String): List<String> {
    if (!p.browser.suggest || p.ownEngine || q.isBlank() || looksLikeLink(q)) return emptyList()
    val u = p.engine.hintsOf(q.trim()) ?: return emptyList()
    return runCatching {
        val a = kotlinx.serialization.json.Json.parseToJsonElement(platform.fetch(u)) as JsonArray
        (a.getOrNull(1) as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank) }
    }.getOrDefault(emptyList()).filter { !it.equals(q.trim(), true) }.distinct().take(6)
}

/** A page opened in the Browser, kept first among those opened lately; not inside a private space, nor where nothing watched is kept. */
fun Store.openedPage(url: String, name: String) {
    if (space != null || !prefs.history || !url.startsWith("http")) return
    val pin = SitePin(url, name.take(120))
    if (prefs.browser.recent.firstOrNull() == pin) return
    // The same page once, at the top, however its address came (YouTube's adds where in a list it was played, and more).
    val me = pageOf(url)
    setPrefs { p -> p.copy(browser = p.browser.copy(recent = (listOf(pin) + p.browser.recent.filter { pageOf(it.url) != me }).distinctBy { pageOf(it.url) }.take(RECENT))) }
}
/** Which page an address is, for the pages opened lately: a YouTube video's its own, else the address without its #… and what tracks where it was clicked from. */
internal fun pageOf(url: String): String {
    youTubeId(url)?.let { return "youtube:$it" }
    val bare = url.substringBefore('#').trimEnd('/')
    val q = bare.substringAfter('?', "")
    if (q.isEmpty()) return bare
    val kept = q.split('&').filter { kv -> kv.isNotEmpty() && kv.substringBefore('=').lowercase().let { k -> !k.startsWith("utm_") && k !in tracking } }
    return bare.substringBefore('?') + if (kept.isEmpty()) "" else "?" + kept.joinToString("&")
}
private val tracking = setOf("fbclid", "gclid", "si", "pp", "feature", "ref", "ref_src", "igshid", "mc_cid", "mc_eid", "spm")
private const val RECENT = 8
/** Pinned to the Browser's start, or unpinned; not inside a private space (its sites are its own). */
fun Store.pinSite(url: String, name: String, on: Boolean) {
    val site = siteOf(url) ?: return
    setPrefs { p -> p.copy(browser = p.browser.copy(pins = p.browser.pins.filter { siteOf(it.url) != site } + (if (on) listOf(SitePin(url, name)) else emptyList()))) }
}
fun Store.pinned(url: String) = siteOf(url)?.let { s -> prefs.browser.pins.any { siteOf(it.url) == s } } == true

/** The Browser's tab: a box that takes an address or words, the person's websites and pins, bookmarks, and the pages opened lately.
 *  On computers and phones a site opens in a tab ([BrowserWindow]), and the tabs left open come back when it is chosen; a television's
 *  Browser opens one site at a time. */
@Composable
fun BrowserScreen(nav: Nav) {
    val store = LocalStore.current
    val tabbed = !store.platform.isTv
    // Its tabs, where some are open: back as they were, unless the Browser was just closed with its cross (its start then).
    LaunchedEffect(Unit) { if (tabbed && store.openTabs.tabs.isNotEmpty() && !BrowserSession.left && Screen.Browse !in nav.stack) nav.push(Screen.Browse) }
    DisposableEffect(Unit) { onDispose { if (nav.tab != Tab.Browser) BrowserSession.left = false } }
    val text = rememberTextFieldState()
    StartPage(nav, text, field = true) { url -> if (tabbed) { store.openTab(url); nav.push(Screen.Browse) } else nav.push(Screen.Site(url)) }
}

/** The Browser's start: its box ([field], or one in a bar above it, typing into [text]), what is typed's suggestions, your websites, bookmarks, the pages opened lately. */
@Composable
internal fun StartPage(nav: Nav, text: androidx.compose.foundation.text.input.TextFieldState, field: Boolean, open: (String) -> Unit) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val p = store.prefs; val inSpace = store.space != null
    val typed = text.text.toString()
    var hints by remember { mutableStateOf<List<String>>(emptyList()) }
    var editing by remember { mutableStateOf(false) }
    LaunchedEffect(typed, p.browser.suggest, p.browser.engine) { delay(180); hints = browserHints(store.platform, p, typed) }
    fun go(t: String = typed) { browserGoes(t, store.prefs)?.let { open(it); text.clearText() } }
    val edge = if (wide) 28.dp else 20.dp
    val first = nav.entry
    val tabs = store.openTabs.tabs
    Column(Modifier.fillMaxSize().then(if (field) Modifier.clearOfTop().padding(top = 28.dp) else Modifier.padding(top = 10.dp))) {
        if (field) Row(Modifier.padding(horizontal = edge).widthIn(max = 760.dp).fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Field(text, tr("Search or type an address"), Modifier.weight(1f).focusRequester(first), androidx.compose.ui.text.input.ImeAction.Go,
                icon = Icons.globe, badge = p.engineName(), onClear = { text.clearText() }) { go() }
            // Tabs left open (the Browser closed with its cross): back to them.
            if (Screen.Browse !in nav.stack && tabs.isNotEmpty() && !store.platform.isTv && !wheelOn()) Button(counted(tabs.size, "tab"), Icons.forward, Look.Primary) { BrowserSession.left = false; nav.push(Screen.Browse) }
        }
        // Under the Wheel, the tabs left open are its left button, saying how many.
        if (field) WheelSides(nav, Tab.Browser, Side(null, counted(tabs.size, "tab"), text = if (tabs.size > 99) "99+" else tabs.size.toString()) { BrowserSession.left = false; nav.push(Screen.Browse) }.takeIf { tabs.isNotEmpty() && Screen.Browse !in nav.stack }, null)
        Margins(56.dp, 64.dp) { LazyColumn(Modifier.fillMaxSize().focusGroup(), contentPadding = PaddingValues(start = edge, end = edge, top = 18.dp, bottom = 120.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (typed.isNotBlank()) {
                // What it would do, first: go to the address, or search for the words; then bookmarks that have them.
                val link = looksLikeLink(typed) && websiteAddress(typed) != null
                item { HintLine(if (link) Icons.globe else Icons.search, if (link) hostIn(websiteAddress(typed)!!) ?: typed else typed, if (link) tr("Go to the site") else p.engineName()) { go() } }
                val q = typed.trim()
                items(store.marks.filter { it.name.contains(q, true) || it.url.contains(q, true) }.take(4), key = { "mark:" + it.url }) { m -> HintLine(Icons.star, m.name.ifBlank { m.url }, hostIn(m.url)?.removePrefix("www."), logo = m.url) { open(m.url); text.clearText() } }
                items(hints) { h -> HintLine(Icons.search, h, null) { go(h) } }
                // The words as a title: a search of the sources, as Search's.
                if (!link) item { HintLine(Icons.sources, tr("Find {1} in your sources", typed.trim()), null) { val q2 = typed.trim(); text.clearText(); nav.stack.clear(); nav.query.setTextAndPlaceCursorAtEnd(q2); nav.openSearch(store); nav.tab = Tab.Search; store.find(q2, null) } }
                return@LazyColumn
            }
            val sites = store.websites.all.filter { !it.off }.map { SiteTileOf(it.address, it.shown, it.site?.icon, it.site?.works == true, added = it) } +
                (if (inSpace) emptyList() else p.browser.pins.filter { pin -> store.websites.of(pin.url) == null }.map { SiteTileOf(it.url, it.name.ifBlank { hostIn(it.url) ?: it.url }, null, false, pinned = true) })
            // Edit: each tile and each page opened lately takes itself away when pressed (a cross on it says so); Done ends it.
            if (editing && sites.isEmpty() && p.browser.recent.isEmpty()) editing = false
            item { Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Txt(tr("Your websites"), type.row, Modifier.weight(1f))
                if (editing) Button(tr("Done"), Icons.check, Look.Primary) { editing = false }
                else if (sites.isNotEmpty() || (!inSpace && p.browser.recent.isNotEmpty())) Button(tr("Edit"), Icons.edit) { editing = true }
            } }
            // A website that is a source is removed as Extensions removes it (or only turned off); a pin only leaves the start.
            fun remove(t: SiteTileOf) {
                val w = t.added
                if (w == null) store.pinSite(t.url, t.name, false)
                else nav.sheet = siteSheet(t, store, nav, null)
            }
            item {
                BoxWithConstraints {
                    val across = maxOf(3, ((maxWidth + 12.dp) / 108.dp).toInt())
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        (sites.map<SiteTileOf, SiteTileOf?> { it } + null).chunked(across).forEach { line ->
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                line.forEach { t -> Box(Modifier.weight(1f)) {
                                    if (t == null) { if (!editing) SiteTile(null, tr("Add"), null, false, onLong = null) { nav.adding = Adding(kind = Kind.Websites) } }
                                    else SiteTile(t.icon, t.name, t.url, t.source, removing = editing, onLong = {
                                        nav.sheet = siteSheet(t, store, nav) { open(t.url) }
                                    }) { if (editing) remove(t) else open(t.url) }
                                } }
                                repeat(across - line.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }
                }
            }
            if (sites.isEmpty()) item { Txt(tr("Websites you add, and sites you pin from the Browser's menu, show here"), type.small, maxLines = 3) }
            val marks = store.marks
            if (marks.isNotEmpty()) {
                item { Row(Modifier.fillMaxWidth().padding(top = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                    Txt(tr("Bookmarks"), type.row, Modifier.weight(1f))
                    if (!store.platform.isTv && marks.size > MARKS_SHOWN) Button(tr("See all {1}", marks.size)) { if (Screen.Browse !in nav.stack) { store.openTab(); nav.push(Screen.Browse) }; BrowserSession.over = 2 }
                } }
                item { MarksRow(store, nav, marks, open) }
            }
            val recent = if (inSpace) emptyList() else p.browser.recent.distinctBy { pageOf(it.url) }
            if (recent.isNotEmpty()) {
                item { Row(Modifier.fillMaxWidth().padding(top = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                    Txt(tr("Opened lately"), type.row, Modifier.weight(1f))
                    Button(tr("Clear")) { store.setPrefs { it.copy(browser = it.browser.copy(recent = emptyList())) } }
                } }
                items(recent, key = { it.url }) { r -> HintLine(null, r.name.ifBlank { r.url }, hostIn(r.url)?.removePrefix("www."), logo = r.url, removing = editing) {
                    if (editing) { val me = pageOf(r.url); store.setPrefs { it.copy(browser = it.browser.copy(recent = it.browser.recent.filter { x -> pageOf(x.url) != me })) } } else open(r.url)
                } }
            }
            // Where it searches, and that the words typed go there.
            item { Txt(tr("{1} gets what you type here. Ads and trackers are blocked on every site", p.engineName()), type.small, Modifier.padding(top = 18.dp), 3) }
        } }
    }
}

/** How many bookmarks the start shows; the rest on their own page. */
private const val MARKS_SHOWN = 9

/** The start's bookmarks: cards in a row (their page's picture, site's icon, name, site), arranged as a television's home row is when one is held;
 *  "+N more" after the first ones, where the rest are. */
@Composable
private fun MarksRow(store: Store, nav: Nav, marks: List<SitePin>, open: (String) -> Unit) {
    val type = LocalType.current
    val along = androidx.compose.foundation.lazy.rememberLazyListState()
    val cardW = 168.dp
    // A television's shows them all (it has no tabs, nor their page of bookmarks).
    val most = if (store.platform.isTv) MARKS_MOST else MARKS_SHOWN
    val row = marks.take(most)
    val arr = rememberRowArranging(along, cardW, 12.dp, { row.map { it.url } }) { l -> store.arrangeMarks(l + marks.drop(most).map { it.url }) }
    val shown = arr.shown(row) { it.url }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (arr.moving != null) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Txt(tr("Drag it into place, or use the arrows"), type.small, Modifier.weight(1f), 2)
            Button(tr("Done"), Icons.check, Look.Primary) { arr.done() }
        }
        androidx.compose.foundation.lazy.LazyRow(Modifier.fillMaxWidth().mouseDrags(along).focusGroup(), along, contentPadding = PaddingValues(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(shown, key = { it.url }) { m ->
                val me = m.url == arr.moving
                Box(arranged(arr, m.url, Unit).width(cardW)) {
                    Column(Modifier.fillMaxWidth().pressable(16.dp, onLong = { arr.hold(m.url) }) { if (arr.moving != null) { if (me) arr.done() else arr.moving = m.url } else open(m.url) }
                        .background(Ink.raised, RoundedCornerShape(16.dp)).then(if (me) Modifier.border(2.dp, Ink.pandan, RoundedCornerShape(16.dp)) else Modifier)) {
                        Box(Modifier.fillMaxWidth().height(88.dp).background(Ink.base, RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)), Alignment.Center) {
                            if (m.pic != null) Poster(directTitle(m.url, m.name), cardW, 88.dp, url = m.pic, radius = 16.dp) {}
                            else Logo(hostIn(m.url)?.let { "https://$it/favicon.ico" }, hostIn(m.url) ?: m.name, 40.dp)
                        }
                        Row(Modifier.padding(10.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                            Logo(hostIn(m.url)?.let { "https://$it/favicon.ico" }, hostIn(m.url) ?: m.name, 20.dp)
                            Column(Modifier.weight(1f)) {
                                Txt(m.name.ifBlank { hostIn(m.url).orEmpty() }, type.small.copy(color = Ink.ivory, fontWeight = FontWeight.SemiBold), maxLines = 1)
                                Txt(hostIn(m.url)?.removePrefix("www.").orEmpty(), type.small, maxLines = 1)
                            }
                        }
                    }
                    ArrangeArrows(arr, m.url, -(20.dp))
                }
            }
            if (marks.size > most) item(key = "more") {
                Box(Modifier.width(cardW).height(138.dp).pressable(16.dp) { if (Screen.Browse !in nav.stack) { store.openTab(); nav.push(Screen.Browse) }; BrowserSession.over = 2 }
                    .border(1.dp, Ink.line, RoundedCornerShape(16.dp)), Alignment.Center) {
                    Txt(tr("+{1} more", marks.size - most), type.label.copy(color = Ink.mute), maxLines = 1)
                }
            }
        }
    }
}

@Immutable private data class SiteTileOf(val url: String, val name: String, val icon: String?, val source: Boolean, val pinned: Boolean = false, /** The website added (a source), where it is one; else a pin. */ val added: MediaServer? = null)

/** A website held: opened by the big button ([open]; none while the start is being edited), then turned off or, last and in red, taken away. */
private fun siteSheet(t: SiteTileOf, store: Store, nav: Nav, open: (() -> Unit)?): Sheet {
    val w = t.added; val from = if (open != null) 1 else 0
    val rows = listOfNotNull<Pair<SheetMark, Pair<String, () -> Unit>>>(
        open?.let { SheetMark(Icons.globe, Hue.slate, 0) to (tr("Open the site") to it) },
        w?.let { SheetMark(Icons.power, Hue.slate, 1) to (tr("Turn off") to { store.turnWebsites(listOf(it.id), true) }) },
        if (w == null) SheetMark(Icons.pin, Hue.slate, 1) to (tr("Remove from the start page") to { store.pinSite(t.url, t.name, false) })
        else SheetMark(Icons.bin, Ink.chili, 1, danger = true) to (tr("Remove it") to { offerServerRemoval(w, store, nav) }),
    )
    return Sheet(t.name, null, rows.map { it.second }, marks = { rows.getOrNull(it)?.first },
        head = SheetHead(null, t.name, hostIn(t.url), if (open != null) Icons.globe else null, if (w != null) mapOf(from to tr("Kept, but not used until you turn it on")) else emptyMap()) {
            Logo(t.icon ?: hostIn(t.url)?.let { "https://$it/favicon.ico" }, t.name, 56.dp)
        })
}

/** A website on the start: its picture and name; a play mark where it is a source too. [url] null: the tile that adds one. */
@Composable
private fun SiteTile(icon: String?, name: String, url: String?, source: Boolean, onLong: (() -> Unit)?, /** A cross on it: pressed, it is taken away. */ removing: Boolean = false, onClick: () -> Unit) {
    val type = LocalType.current
    Column(Modifier.fillMaxWidth().pressable(18.dp, onLong = onLong, onClick = onClick).background(Ink.raised, RoundedCornerShape(18.dp)).padding(vertical = 14.dp, horizontal = 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
        Box {
            if (url == null) Box(Modifier.size(44.dp).border(1.dp, Ink.line, RoundedCornerShape(12.dp)), Alignment.Center) { Icon(Icons.plus, 20.dp, Ink.mute) }
            else Logo(icon ?: hostIn(url)?.let { "https://$it/favicon.ico" }, name, 44.dp)
            if (source) Box(Modifier.align(Alignment.BottomEnd).offset(4.dp, 4.dp).size(18.dp).background(Ink.pandan, RoundedCornerShape(9.dp)), Alignment.Center) { Icon(Icons.play, 10.dp, Ink.on) }
            if (removing) Box(Modifier.align(Alignment.TopEnd).offset(6.dp, (-6).dp).size(20.dp).background(Ink.chili, RoundedCornerShape(10.dp)), Alignment.Center) { Icon(Icons.close, 11.dp, Ink.ivory) }
        }
        Txt(name, type.small.copy(color = Ink.ivory, fontWeight = FontWeight.SemiBold), maxLines = 1)
    }
}

/** A line under the box, or of those opened lately: a sign (or the site's picture), its words and what it is. */
@Composable
internal fun HintLine(icon: androidx.compose.ui.graphics.vector.ImageVector?, text: String, note: String?, logo: String? = null, /** A cross at its end: pressed, it is taken away. */ removing: Boolean = false, onClick: () -> Unit) {
    val type = LocalType.current
    Row(Modifier.fillMaxWidth().pressable(14.dp, onClick = onClick).background(Ink.raised, RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 11.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        if (logo != null) Logo(hostIn(logo)?.let { "https://$it/favicon.ico" }, hostIn(logo) ?: text, 24.dp) else if (icon != null) Icon(icon, 18.dp, Ink.mute)
        Txt(text, type.label, Modifier.weight(1f), 1)
        note?.let { Txt(it, type.small, maxLines = 1) }
        if (removing) Icon(Icons.close, 16.dp, Ink.chili)
    }
}

/** The Browser's settings, a profile's own. */
@Serializable @Immutable data class BrowserPrefs(
    /** Its tab in the navigation bar: a setting of its own, not in [Prefs.hiddenTabs], which an app from before it couldn't read. */
    val tab: Boolean = true,
    /** Where its box searches ([Engine]'s id); "own" is [own], an address with %s where the words go. */
    val engine: String = "google", val own: String = "",
    /** The engine's suggestions as words are typed in its box (what is typed goes to it). */
    val suggest: Boolean = true,
    /** Sites pinned to its start, and the pages opened lately (the newest first). */
    val pins: List<SitePin> = emptyList(), val recent: List<SitePin> = emptyList(),
    /** Pages bookmarked, in the person's order (BrowserTabs.kt). */
    val marks: List<SitePin> = emptyList(),
    /** A computer's bookmarks bar, under the address. */
    val marksBar: Boolean = true,
    /** Pages may be looked inside with a developer's tools (Safari's, Chrome's DevTools): this device's alone, never synced ([deviceOnly]). */
    val inspect: Boolean = false,
    /** A video a page plays offered in a card as it is found (play it, download it); off, only while the Downloads key is open. */
    val offerVideos: Boolean = true,
    /** The language its pages are translated into (Translate this page); "" as the app's. */
    val translateTo: String = "",
    /** A page not in that language offers to be translated (BrowserTranslate.kt), every one. */
    val offerTranslate: Boolean = true,
    /** Pages translated as they open, without asking. */
    val autoTranslate: AutoTranslate = AutoTranslate.Never,
    /** The languages whose pages are always translated (with [AutoTranslate.Chosen]), never offered, and the sites never offered on. */
    val alwaysTranslate: List<String> = emptyList(), val neverOffer: List<String> = emptyList(), val neverOfferSites: List<String> = emptyList(),
    /** Sites whose ads are let through (the shield's panel), as [siteOf] names them: a site that stops working with an ad blocker. */
    val adsAllowed: List<String> = emptyList(),
)

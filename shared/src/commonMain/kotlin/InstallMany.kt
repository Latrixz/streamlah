package com.streamlah


import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

// Discover's Install all (Du5ht, Discord): everything the filters show, of every kind and list, asked first.

/** Above so many extensions in all, those here and those to come, Install all says that it may slow the device. */
const val MANY_EXTENSIONS = 100

/** Of the extensions shown, those Install all [add]s, and how many it leaves out: here already, the same one from another list, to be set up first, down or not for this device. */
@Immutable data class Gathered(val add: List<Offer>, val had: Int = 0, val twice: Int = 0, val setUp: Int = 0, val not: Int = 0) { val left get() = had + twice + setUp + not }

/** [shown] sorted into those to add and those left out. The same one in several lists is added once: one said to work, else the first shown. */
fun Discovery.gather(shown: List<Offer>, saved: Saved): Gathered {
    // Looked up, not gone through for each of thousands.
    val here = saved.installed.mapTo(HashSet()) { it.info.internalName + "|" + it.repo?.trimEnd('/') }
    val names = saved.installed.mapTo(HashSet()) { it.info.internalName }
    val addons = saved.addons.mapTo(HashSet()) { it.base }
    val scrapers = HashSet<String>(); val scraperIds = HashSet<String>()
    for (l in saved.nuvio) for (x in l.scrapers) if (l.on(x)) { scrapers += l.url + "|" + x.id; scraperIds += x.id }
    var had = 0; var twice = 0; var setUp = 0; var not = 0
    val add = LinkedHashMap<String, Offer>()
    for (o in shown) when {
        if (o.addon != null) o.addon.addon.base in addons else if (o.scraper != null) o.list + "|" + o.id in scrapers else o.id + "|" + o.list.trimEnd('/') in here -> had++
        not(o) != null -> not++
        o.setup -> setUp++
        o.scraper != null && o.id in scraperIds || o.plugin != null && o.id in names && elsewhere(o) != null -> twice++
        else -> {
            val key = o.eco.name + "|" + o.id
            val was = add[key]
            if (was == null) add[key] = o else { twice++; if (was.working != true && o.working == true) add[key] = o }
        }
    }
    return Gathered(add.values.toList(), had, twice, setUp, not)
}

/** How many extensions are here and on, of every kind. */
val Store.extensionsOn get() = saved.installed.count { !it.off } + saved.addons.count { !it.off } + saved.nuvio.sumOf { l -> l.scrapers.count(l::on) }

/** What Install all would add of those [shown], worked out off the screen's thread; null where nothing narrows them, or there aren't two. */
@Composable
fun gathered(f: Finding, shown: List<Offer>?): Gathered? {
    val store = LocalStore.current; val d = store.discovery
    val narrowed = f.narrowed && !d.partial && shown != null
    val saved = store.saved
    val got = remember { mutableStateOf<Gathered?>(null) }
    LaunchedEffect(narrowed, shown, saved.installed, saved.addons, saved.nuvio, saved.repos) {
        got.value = if (!narrowed || shown == null) null else withContext(Dispatchers.Default) { d.gather(shown, saved) }
    }
    return got.value?.takeIf { narrowed && it.add.size > 1 }
}

/** Installs many of Discover's, of any kind and list. Goes on while other pages are open; one at a time. */
class InstallMany(private val store: Store, private val d: Discovery) {
    class Run(val offers: List<Offer>) {
        var done by mutableIntStateOf(0); internal set
        var added by mutableIntStateOf(0); internal set
        var failed by mutableStateOf<List<Offer>>(emptyList()); internal set
        var over by mutableStateOf(false); internal set
    }
    var run by mutableStateOf<Run?>(null); private set
    private var job: Job? = null

    fun start(offers: List<Offer>): Job? {
        if (offers.isEmpty() || run?.over == false) return null
        val r = Run(offers); run = r
        val tally = Mutex()
        suspend fun did(o: Offer) = tally.withLock { r.done++; if (d.installed(o)) r.added++ else r.failed += o }
        return store.scope.launch {
            val ids = ArrayList<String>()
            try {
                coroutineScope {
                    launch {
                        val by = HashMap<String, Offer>()
                        val what = offers.filter { it.plugin != null }.mapNotNull { o ->
                            val repo = d.repoOf(o)?.let(store::keepRepo) ?: return@mapNotNull null.also { did(o) }
                            val info = repo.plugins.firstOrNull { it.internalName == o.id } ?: o.plugin!!
                            by[repo.url + info.internalName] = o; repo to info
                        }
                        ids += by.keys
                        store.installAll(what) { repo, info -> by[repo.url + info.internalName]?.let { did(it) } }
                    }
                    launch {
                        // A list not here yet comes with only these on; one here has them turned on.
                        val scrapers = offers.filter { it.scraper != null }
                        for ((url, l) in scrapers.groupBy { it.list }) {
                            if (d.nuvioOf(l[0]) == null && store.addNuvio(url).await()) { store.notice = null; d.nuvioOf(l[0])?.let { store.turnAll(it, false) } }
                            for (o in l) { d.nuvioOf(o)?.let { n -> n.scrapers.firstOrNull { it.id == o.id }?.let { x -> if (!n.on(x)) store.turn(n, x) } }; did(o) }
                        }
                        // They find streams for Cinemeta's titles, so it comes too, unless it is among the add-ons coming.
                        if (scrapers.any(d::installed) && (store.saved.addons.map { it.base } + offers.mapNotNull { it.addon?.addon?.base }).none { "cinemeta" in it }) adding.withLock { store.addAddon("https://v3-cinemeta.strem.io").await() }
                    }
                    launch { for (o in offers.filter { it.addon != null }) { adding.withLock { if (store.addAddon(o.addon!!.url).await()) store.notice = null }; did(o) } }
                }
            } finally {
                // Stopped: those not begun aren't busy any more, and what came stands as after any install.
                for (id in ids) store.busy.remove(id)
                store.takeStanding(); r.over = true
            }
        }.also { job = it }
    }
    /** Add-ons are added one at a time ([Store.addAddon]). */
    private val adding = Mutex()
    /** No more of them; those installed stay. */
    fun stop() { job?.cancel(CancellationException("Stopped")) }
    fun again() { val f = run?.takeIf { it.over }?.failed ?: return; run = null; start(f) }
    fun close() { if (run?.over == true) run = null }
}

/** Install all, asked: what would come, and what the filters are, in words. */
@Immutable class InstallAsk(val gathered: Gathered, val narrowed: String)

/** The filters as they are set, one after another. */
private fun Finding.said(d: Discovery) = listOfNotNull(text.text.toString().trim().takeIf { it.isNotEmpty() }?.let { "“$it”" }, purpose.takeIf { it != Purpose.All }?.label, languageSaid(),
    from?.tag, lists.takeIf { it.isNotEmpty() }?.let { listsSaid(d) }, tr("Working only").takeIf { working }).joinToString("  ·  ")

/** How many of each app's, one after another. */
private fun kindsSaid(l: List<Offer>) = l.groupingBy { it.eco }.eachCount().entries.sortedByDescending { it.value }.joinToString("  ·  ") { it.key.tag + " " + it.value }

/** On Discover, once its filters narrow it: Install all of what they show; while it goes, how far it is; then what came of it. */
@Composable
fun InstallManyCard(f: Finding, g: Gathered?, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val many = store.discovery.many
    val run = many.run; val wide = LocalWide.current
    if (run == null && g == null) return
    val key = remember { FocusRequester() }
    // A remote stays on the card as its button changes: asked, stopped, over.
    var here by remember { mutableStateOf(false) }
    if (store.platform.keys) LaunchedEffect(nav.closedSheet, run?.over) { if (here) { key.take(); if (run == null || run.over) here = false } }
    val again = { here = true; many.again() }
    val title = when {
        run == null -> tr("{1} to install fit your filters", g!!.add.size)
        !run.over -> tr("Installing {1} of {2}", minOf(run.done + 1, run.offers.size), run.offers.size)
        run.failed.isEmpty() -> tr("{1} added", counted(run.added, "extension"))
        else -> tr("{1} added, {2} could not be", counted(run.added, "extension"), run.failed.size)
    }
    // Check sources is of CloudStream's: offered where some of those came.
    val checks = run != null && run.over && run.offers.any { it.eco == Ecosystem.CloudStream && it !in run.failed } && run.added > 0
    val note = when { run == null -> kindsSaid(g!!.add); !run.over -> tr("You can leave this page: it goes on."); checks -> tr("Check sources says which work, and how fast."); else -> null }
    val keys = @Composable {
        when {
            run == null -> Button(tr("Install all"), Icons.download.takeIf { wide }, Look.Primary, Modifier.focusRequester(key)) { here = true; nav.installAsk = InstallAsk(g!!, f.said(store.discovery)) }
            !run.over -> Button(tr("Stop"), modifier = Modifier.focusRequester(key)) { here = true; many.stop() }
            else -> {
                if (checks) Button(tr("Check sources"), look = Look.Primary, modifier = Modifier.focusRequester(key)) { many.close(); nav.push(Screen.CheckSources()) }
                if (run.failed.isNotEmpty()) Button(tr("Try again"), modifier = if (checks) Modifier else Modifier.focusRequester(key)) { again() }
                Button(tr("Close"), look = Look.Quiet, modifier = if (checks || run.failed.isNotEmpty()) Modifier else Modifier.focusRequester(key)) { many.close() }
            }
        }
    }
    val words = @Composable { m: Modifier ->
        Column(m) {
            Txt(title, type.label, maxLines = 4)
            if (note != null) Txt(note, type.small, Modifier.padding(top = 3.dp), 3)
            if (run != null && !run.over) Box(Modifier.padding(top = 10.dp).fillMaxWidth().height(5.dp).background(Ink.line, RoundedCornerShape(3.dp))) {
                Box(Modifier.fillMaxWidth(run.done.toFloat() / run.offers.size).fillMaxHeight().background(Ink.pandan, RoundedCornerShape(3.dp)))
            }
        }
    }
    val card = Modifier.padding(top = 10.dp).fillMaxWidth().background(Ink.raised, RoundedCornerShape(18.dp)).border(1.dp, Ink.line, RoundedCornerShape(18.dp)).padding(14.dp)
    // A phone's buttons are below once there are several, or in a long language they'd leave the words no room.
    if (wide || run == null || !run.over) Row(card, Arrangement.spacedBy(14.dp), Alignment.CenterVertically) { words(Modifier.weight(1f)); keys() }
    else Column(card, Arrangement.spacedBy(12.dp)) { words(Modifier.fillMaxWidth()); Row(Modifier.scrollsAcross(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) { keys() } }
}

/** What Install all would add, by app, each to be left out by a tick; what it leaves out and why; and a word where that makes very many. */
@Composable
fun BoxScope.InstallPanel(a: InstallAsk, nav: Nav, slide: Modifier) {
    val store = LocalStore.current; val type = LocalType.current; val g = a.gathered
    fun close() { if (nav.installAsk === a) { nav.installAsk = null; nav.closedSheet++ } }
    val kinds = remember(a) { g.add.groupBy { it.eco }.entries.sortedByDescending { it.value.size } }
    val out = remember(a) { mutableStateListOf<Ecosystem>() }
    val chosen = g.add.filter { it.eco !in out }
    val inAll = store.extensionsOn + chosen.size
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { first.take() }
    Panel(::close, slide, nav.installAsk === a) {
        Column(Modifier.padding(horizontal = 24.dp)) {
            Txt(tr("Install {1}?", counted(chosen.size, "extension")), type.title, maxLines = 2)
            Txt(a.narrowed, type.small, Modifier.padding(top = 4.dp), 3)
        }
        Margins(60.dp, 60.dp) { val barred = rememberLazyListState(); LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth().scrollBar(barred), barred, contentPadding = PaddingValues(24.dp, 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (inAll > MANY_EXTENSIONS && chosen.isNotEmpty()) item(key = " many") {
                Column(Modifier.fillMaxWidth().border(1.dp, WARM, RoundedCornerShape(14.dp)).padding(14.dp)) {
                    Txt(tr("That makes {1} with those you have", counted(inAll, "extension")), type.label.copy(color = WARM), maxLines = 3)
                    Txt(tr("So many can slow down searching and this device. Narrow the filters, or turn off some you don't use."), type.small, Modifier.padding(top = 3.dp), 6)
                }
            }
            items(kinds, key = { it.key.name }) { (eco, l) -> TickLine(eco.tag, l.size, eco !in out) { if (eco in out) out -= eco else out += eco } }
            if (g.left > 0) item(key = " left") {
                Column(Modifier.padding(top = 6.dp), Arrangement.spacedBy(3.dp)) {
                    Txt(tr("Left out"), type.label)
                    if (g.had > 0) Txt(tr("Installed already: {1}", g.had), type.small, maxLines = 2)
                    if (g.twice > 0) Txt(tr("The same source from another list: {1}", g.twice), type.small, maxLines = 2)
                    if (g.setUp > 0) Txt(tr("To be set up first: {1}", g.setUp), type.small, maxLines = 2)
                    if (g.not > 0) Txt(tr("Down, or not for this device: {1}", g.not), type.small, maxLines = 2)
                }
            }
        } }
        Row(Modifier.padding(horizontal = 24.dp).fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
            Button(tr("Not now"), modifier = Modifier.weight(1f)) { close() }
            Button(tr("Install {1}", chosen.size), null, Look.Primary, Modifier.weight(1f).focusRequester(first), enabled = chosen.isNotEmpty()) { store.discovery.many.close(); store.discovery.many.start(chosen); close() }
        }
    }
}
private val WARM = androidx.compose.ui.graphics.Color(0xFFE0A84A)

/** A name, how many, and a tick. */
@Composable
private fun TickLine(name: String, count: Int?, on: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val type = LocalType.current
    Row(modifier.fillMaxWidth().pressable(14.dp, onClick = onClick).semantics { role = Role.Checkbox; selected = on }.background(Ink.line, RoundedCornerShape(14.dp)).padding(14.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Txt(name, type.label, Modifier.weight(1f), 2)
        if (count != null) Txt(count.toString(), type.small)
        Tick(on)
    }
}

/** The lists chosen, as its chip says them: one by its name, several by how many. */
private fun Finding.listsSaid(d: Discovery): String = when (lists.size) {
    0 -> tr("All")
    1 -> d.offers.firstOrNull { it.list in lists }?.listName ?: "1"
    else -> lists.size.toString()
}

/** Discover's filter by list: one or several of them ([ListsPanel]). */
@Composable
fun ListsChip(f: Finding, nav: Nav) {
    val store = LocalStore.current; val back = remember { FocusRequester() }
    var opened by remember { mutableStateOf(false) }
    if (store.platform.keys) LaunchedEffect(nav.closedSheet) { if (opened) { opened = false; back.take() } }
    Chip(tr("Lists: {1}", f.listsSaid(store.discovery)), f.lists.isNotEmpty(), Modifier.focusRequester(back)) { opened = true; nav.listsFor = f }
}

/** Which lists Discover shows, ticked: each at once; all of them with none ticked. */
@Composable
fun BoxScope.ListsPanel(f: Finding, nav: Nav, slide: Modifier) {
    val store = LocalStore.current; val type = LocalType.current; val offers = store.discovery.offers
    fun close() { if (nav.listsFor === f) { nav.listsFor = null; nav.closedSheet++ } }
    val lists by produceState<List<Triple<String, String, Int>>>(emptyList(), offers, store.adult) {
        val adult = store.adult
        value = withContext(Dispatchers.Default) { offers.filter { it.nsfw == adult }.groupBy { it.list }.map { (u, l) -> Triple(u, l[0].listName, l.size) }.sortedWith(compareByDescending<Triple<String, String, Int>> { it.third }.thenBy { it.second.lowercase() }) }
    }
    val query = remember { TextFieldState() }; val q = query.text.toString().trim()
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { first.take() }
    Panel(::close, slide, nav.listsFor === f) {
        Txt(tr("Lists"), type.title, Modifier.padding(horizontal = 24.dp))
        if (lists.size > 12) Field(query, tr("Find a list"), Modifier.padding(horizontal = 24.dp).fillMaxWidth(), ImeAction.Search, ground = Ink.line, onClear = { query.clearText() }) { }
        Margins(60.dp, 60.dp) { val barred = rememberLazyListState(); LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth().scrollBar(barred), barred, contentPadding = PaddingValues(24.dp, 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (q.isEmpty()) item(key = " all") { TickLine(tr("All lists"), null, f.lists.isEmpty(), Modifier.focusRequester(first)) { f.lists = emptySet() } }
            items(lists.filter { q.isEmpty() || it.second.contains(q, ignoreCase = true) }, key = { it.first }) { (u, name, n) -> TickLine(name, n, u in f.lists) { f.lists = if (u in f.lists) f.lists - u else f.lists + u } }
        } }
        Button(tr("Done"), null, Look.Primary, Modifier.padding(horizontal = 24.dp).fillMaxWidth()) { close() }
    }
}

package com.streamlah

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * The same source added from more than one list (Neko Daioh, Discord: 240 extensions, and no telling which of two alike is the one
 * left behind). Turned on in Extensions, Installed ([AppLook.twins]); each copy says when it was last worked on, and the person
 * picks what goes: nothing is removed by itself.
 */
@Immutable class SameSource(/** What the copies are called; several where the same extensions share several sources. */ val names: List<String>, val copies: List<Installed>)

/** CloudStream's sources ([vega]: Vega's providers) that came in more than one extension, by name, the case and marks aside. */
fun Store.sameSources(vega: Boolean): List<SameSource> {
    val from = HashMap<String, Installed>(); for (i in saved.installed) for (s in i.sources) from.getOrPut(s.id) { i }
    return sameSources(checkable.filter { it.vega == vega }.mapNotNull { s -> from[s.id]?.let { s.name to it } })
}
fun sameSources(of: List<Pair<String, Installed>>): List<SameSource> = of.filter { sourceNorm(it.first).isNotEmpty() }.groupBy { sourceNorm(it.first) }.values
    .map { all -> all.first().first to all.map { it.second }.distinctBy { it.key } }.filter { it.second.size > 1 }
    // Two extensions that share several sources are compared once.
    .groupBy { (_, copies) -> copies.map { it.key }.toSet() }.values.map { g -> SameSource(g.map { it.first }, g.first().second) }.sortedBy { it.names.first().lowercase() }

/** How many sources were added twice, CloudStream's and Vega's together. */
private fun Store.twiceInAll() = (sameSources(false) + sameSources(true)).sumOf { it.names.size }
/** Whether they are news to who hasn't turned on looking for them: a notice at the top of Installed, until it is closed; again once there are more. */
fun Store.twiceNews() = !prefs.app.twins && twiceInAll() > prefs.app.twinsSeen
/** The notice closed: these aren't said again. */
fun Store.hideTwice() { val n = twiceInAll(); setPrefs { it.copy(app = it.app.copy(twinsSeen = n)) } }
/** Find sources added twice, on or off; turned off, those there now aren't said by the notice either. */
fun Store.findTwice(on: Boolean) { val n = twiceInAll(); setPrefs { it.copy(app = it.app.copy(twins = on, twinsSeen = if (on) it.app.twinsSeen else n)) } }

/**
 * When an extension was last worked on ([code], its own files' last change) and when the list it is in was last published ([list]);
 * 0 where it isn't known. A list's files are all written again at each publish, so that date is every extension's in it: it only
 * says that none in it is newer.
 */
@Serializable @Immutable data class LastWorked(val code: Long = 0, val list: Long = 0, /** When it was asked. */ val asked: Long = 0) {
    /** No later than this was the copy here changed; 0 where nothing is known. */
    val latest get() = if (code > 0 && list > 0) minOf(code, list) else maxOf(code, list)
    /** Surely changed at this time; null where only its list's date is known. */
    val sure get() = latest.takeIf { code > 0 }
}

/** Whether [a] was surely changed after [b]; false where that can't be said. */
private fun newer(a: Installed, b: Installed, worked: Map<String, LastWorked>): Boolean {
    val at = worked[a.key]?.sure ?: return false
    return (worked[b.key]?.latest ?: 0).let { it in 1 until at }
}
/** The copy surely newer than each of the others; null where that can't be said. */
fun newestOf(copies: List<Installed>, worked: Map<String, LastWorked>): Installed? = copies.firstOrNull { c -> copies.all { it.key == c.key || newer(c, it, worked) } }

/**
 * Those that can go for a newer copy: each of their sources has one surely newer, and they aren't [used] here. So the newest of each
 * source always stays, as do one with a source found nowhere else and one whose age isn't known.
 */
fun olderOnes(same: List<SameSource>, worked: Map<String, LastWorked>, used: (Installed) -> Boolean): Set<String> =
    same.flatMap { it.copies }.distinctBy { it.key }.filter { i ->
        val inn = same.filter { s -> s.copies.any { it.key == i.key } }
        val covered = inn.flatMap { it.names }.map(::sourceNorm).toSet()
        !used(i) && i.sources.all { sourceNorm(it.name) in covered } && inn.all { s -> s.copies.any { newer(it, i, worked) } }
    }.map { it.key }.toSet()

/** Where GitHub tells when [i] was last changed (null where its own files can't be told), and when its list was published. Null for one kept elsewhere. */
internal fun datesOf(i: Installed): Pair<String?, String?>? {
    val u = i.info.url
    val m = Regex("^https://raw\\.githubusercontent\\.com/([^/]+)/([^/]+)/(?:refs/heads/)?([^/]+)/(.+)$").find(u)
        ?: Regex("^https://github\\.com/([^/]+)/([^/]+)/raw/(?:refs/heads/)?([^/]+)/(.+)$").find(u)
        ?: Regex("^https://cdn\\.jsdelivr\\.net/gh/([^/]+)/([^/@]+)@([^/]+)/(.+)$").find(u)
    val at = "https://github.com/"
    if (m == null) return Regex("^https://github\\.com/([^/]+)/([^/]+)/releases/download/").find(u)?.let { r -> "$at${r.groupValues[1]}/${r.groupValues[2]}/commits/HEAD/${encodePart(i.info.internalName)}.atom" to null }
    val (who, repo, branch, path) = m.destructured
    // Vega's providers are kept beside their list, each in a folder of its own; a CloudStream extension's code is in the folder
    // named as it is, on the main branch (its built file, on another, is written again at every publish).
    val own = if (i.sources.any { it.vega }) "$branch/${path.trimEnd('/')}" else "HEAD/${encodePart(i.info.internalName)}"
    return "$at$who/$repo/commits/$own.atom" to "$at$who/$repo/commits/$branch.atom"
}
/** The newest change a GitHub feed of commits names, in ms; 0 where it names none. */
internal fun lastChange(feed: String): Long = feed.substringAfter("<entry>", "").substringAfter("<updated>", "").substringBefore("</updated>").let { isoMs(it) ?: 0L }

/**
 * When extensions were last worked on, asked of GitHub's feeds of changes (its API answers only 60 questions an hour) as the page of
 * same sources is opened, only for those on it, and kept for a day. This device's own: not a choice.
 */
class ExtensionDates(private val store: Store) {
    val known = mutableStateMapOf<String, LastWorked>()
    var asking by mutableStateOf(false); private set
    private val lock = Mutex(); private var read = false
    private val plain = Json { ignoreUnknownKeys = true }
    suspend fun ask(these: List<Installed>) = lock.withLock {
        val p = store.platform
        if (!read) { read = true
            withContext(Dispatchers.Default) { runCatching { p.read(FILE)?.let { plain.decodeFromString<Map<String, LastWorked>>(it) } }.getOrNull() }?.let { known.putAll(it) }
        }
        val now = p.now()
        val due = these.distinctBy { it.key }.filter { i -> known[i.key].let { it == null || now - it.asked !in 0 until DAY } }.mapNotNull { i -> datesOf(i)?.let { i to it } }
        if (due.isEmpty()) return@withLock
        asking = true
        try {
            val few = Semaphore(6)
            // Null where it couldn't be asked (offline, or too often): asked again the next time. Not there (404): 0.
            suspend fun change(url: String): Long? = few.withPermit {
                try { withTimeout(15_000) { withContext(Dispatchers.Default) { lastChange(p.fetch(url)) } } }
                catch (_: TimeoutCancellationException) { null } catch (e: CancellationException) { throw e } catch (e: Throwable) { if ("404" in e.message.orEmpty()) 0L else null }
            }
            coroutineScope {
                val lists = due.mapNotNull { it.second.second }.distinct().associateWith { u -> async { change(u) } }
                for ((i, urls) in due) launch {
                    val code = urls.first?.let { change(it) }; val list = urls.second?.let { lists.getValue(it).await() }
                    if (code == null && list == null) return@launch
                    // One of the two not told yet: shown, but not kept as known.
                    known[i.key] = LastWorked(code ?: 0, list ?: 0, if (code == null || urls.second != null && list == null) 0 else now)
                }
            }
        } finally { asking = false }
        val here = store.saved.installed.mapTo(HashSet()) { it.key }
        val keep = known.filter { (k, v) -> k in here && v.asked > 0 }
        withContext(Dispatchers.Default) { runCatching { p.write(FILE, plain.encodeToString(keep)) } }
    }
    private companion object { const val FILE = "extension-dates.json"; const val DAY = 86_400_000L }
}

/** The same sources, one beneath the other's copies: from which list each is, how old, whether it works and is used here; those chosen are removed, asked first. */
@Composable
fun SameSourcesScreen(nav: Nav, vega: Boolean = false) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val edge = if (wide) 28.dp else 20.dp
    val first = remember { FocusRequester() }
    if (store.platform.keys) LaunchedEffect(Unit) { first.take() }
    val same = remember(store.saved.installed, store.checkable, vega) { store.sameSources(vega) }
    val worked = store.dates.known
    LaunchedEffect(same) { store.dates.ask(same.flatMap { it.copies }) }
    LaunchedEffect(Unit) { store.readChecks(); runCatching { store.readKeptSources() } }
    val chosen = remember { mutableStateListOf<String>() }
    LaunchedEffect(same) { val here = same.flatMap { s -> s.copies.map { it.key } }.toSet(); chosen.retainAll(here) }
    val older = olderOnes(same, worked) { store.usedHere(it) }
    val allOlder = older.isNotEmpty() && older.all { it in chosen }
    store.platform.BackHandler(chosen.isNotEmpty()) { chosen.clear() }
    Column(Modifier.fillMaxSize().ground().clearOfTop()) {
        val buttons = @Composable {
            if (store.dates.asking) Busy()
            Button(tr("Choose the older ones"), Icons.check.takeIf { allOlder }, enabled = older.isNotEmpty(), modifier = Modifier.focusRequester(first)) { if (allOlder) chosen.removeAll(older) else chosen.addAll(older.filter { it !in chosen }) }
            Button(tr("Remove {1}", counted(chosen.size, "extension")), Icons.bin, Look.Primary, enabled = chosen.isNotEmpty()) { askCopies(store.saved.installed.filter { it.key in chosen }, store, nav) }
        }
        Row(Modifier.fillMaxWidth().padding(start = edge, end = edge, top = 24.dp, bottom = 6.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
            BackKey(nav)
            Column(Modifier.weight(1f)) {
                Txt(tr("Added twice"), type.title, maxLines = 2)
                Txt(tr("The same source from more than one list. Choose the copies to remove."), type.small, Modifier.padding(top = 3.dp), 4)
            }
            if (wide) buttons()
        }
        if (!wide) Row(Modifier.padding(start = edge, end = edge, bottom = 6.dp).scrollsAcross(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) { buttons() }
        Margins(70.dp, 70.dp) { val barred = rememberLazyListState(); LazyColumn(Modifier.weight(1f).fillMaxWidth().scrollBar(barred), barred, contentPadding = PaddingValues(edge, 8.dp, edge, 100.dp)) {
            if (same.isEmpty()) item { Txt(tr("No source is added twice"), type.body, maxLines = 3) }
            items(same, key = { s -> s.copies.joinToString("|") { it.key } }) { s ->
                val newest = newestOf(s.copies, worked)
                Column(Modifier.padding(bottom = 18.dp)) {
                    Txt(s.names.joinToString(", "), type.row, Modifier.padding(start = 4.dp, bottom = 8.dp), 2)
                    Joined(s.copies) { i ->
                        val on = i.key in chosen
                        val own = i.sources.firstOrNull { x -> s.names.any { sourceNorm(it) == sourceNorm(x.name) } }
                        CopyLine(i, listName(store, i).takeIf { i.repo != null } ?: tr("Without a list"), own?.site?.let(::hostIn)?.removePrefix("www."), whenWorked(store, i), newest?.key == i.key, store.usedHere(i),
                            own?.let { store.checks[it.id] }?.takeIf { !it.running && it.at > 0 }?.health, on) { if (on) chosen.remove(i.key) else chosen.add(i.key) }
                    }
                }
            }
        } }
    }
}

/** How old a copy is, in words: its own last change, or only its list's; "" while it is still asked. */
private fun whenWorked(store: Store, i: Installed): String {
    val w = store.dates.known[i.key]; val now = store.platform.now()
    return when {
        w != null && w.sure != null -> tr("Last updated {1}", ago(now - w.latest))
        w != null && w.list > 0 -> tr("Its list was last published {1}", ago(now - w.list))
        store.dates.asking && w == null -> ""
        else -> tr("When it was last updated isn't known")
    }
}

/** Asked before the copies chosen go: which, from which lists, and any source no copy would be left of. */
private fun askCopies(these: List<Installed>, store: Store, nav: Nav) {
    if (these.isEmpty()) return
    val keys = these.map { it.key }.toSet()
    val left = store.saved.installed.filter { it.key !in keys }.flatMap { it.sources }.map { sourceNorm(it.name) }.toSet()
    val lost = these.flatMap { it.sources }.map { it.name }.distinctBy(::sourceNorm).filter { sourceNorm(it) !in left }
    val note = listOfNotNull(
        these.joinToString("\n") { i -> listOf(i.info.name, listName(store, i)).distinct().joinToString("  ·  ") },
        if (lost.isEmpty()) null else tr("No copy is left of: {1}", lost.joinToString(", ")),
        tr("Their lists stay, to add any of them again."),
    ).joinToString("\n\n")
    nav.sheet = Sheet(tr("Remove {1}?", counted(these.size, "extension")), note, listOf(tr("Keep them") to {}, tr("Remove them") to {
        val sources = these.flatMap { it.sources }; val wasOn = sources.any { it.id == store.current?.id }
        store.forgetSources(sources)
        if (wasOn) { nav.banner = 0; nav.opened = null; nav.lead = null; nav.stage = true; nav.homeTop++ }
    }))
}

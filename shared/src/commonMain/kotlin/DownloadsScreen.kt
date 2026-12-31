package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.*
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.border
import androidx.compose.ui.draw.shadow
import androidx.compose.animation.togetherWith
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull

private val sizes = listOf(0, 1080, 720, 480)
/** Heights that are names of a quality. */
private val USUAL = setOf(4320, 2160, 1440, 1080, 720, 576, 540, 480, 360, 240, 144)
fun sizeName(s: Int) = if (s == 0) tr("The best there is") else "${s}p"

/**
 * What a download is asked for, in one panel ([DownloadPanel]): [t] with its source's own address; which of it, as [choices] to pick
 * from (one where there is nothing to choose), [chosen] first; a film, or a manga's chapters ([reading]: no stream or size to choose).
 */
@Immutable class DownloadAsk(val t: Title, val choices: List<Pair<String, List<Episode>>>, val chosen: Int, val film: Boolean, val art: String?, val reading: Boolean, /** Said where they are chosen one by one: how to download just one from its page. */ val hint: String? = null, /** Some of it is downloaded already: a way to it. */ val seeKept: Boolean = false,
    /** All there are to choose from one by one (Choose…), where there are several. */ val pool: List<Episode> = emptyList(),
    /** How large one comes to at each size, and the room left, where they are known already rather than found out (a test's). */ val known: Map<Int, Long>? = null, val knownFree: Long? = null,
    /** The stream each size would be downloaded from, where known already (a test's). */ val knownFrom: Map<Int, Stream>? = null,
    /** The heights inside its lists of streams, by address, where known already (a test's). */ val knownHeights: Map<String, List<Int>> = emptyMap(),
    /** The subtitles' languages inside its video, where known already (a test's): its source then has none apart. */ val knownInside: List<String>? = null,
    /** The languages of the sound in its lists of streams, by address, where known already (a test's). */ val knownSounds: Map<String, List<String>> = emptyMap())

/** Asks which, how large, and whether it fits, and begins. */
fun askDownload(store: Store, nav: Nav, t: Title, choices: List<Pair<String, List<Episode>>>, film: Boolean, art: String?, reading: Boolean, chosen: Int = 0, hint: String? = null, seeKept: Boolean = false, pool: List<Episode> = emptyList()) {
    val kept = choices.filter { it.second.isNotEmpty() }
    if (kept.isEmpty()) { if (seeKept) { nav.stack.clear(); nav.showDownloads() } else store.notice = tr("There is nothing left to download"); return }
    nav.downloadAsk = DownloadAsk(t, kept, chosen.coerceIn(0, kept.size - 1), film, art, reading, hint, seeKept, pool)
}

/** Its streams to choose one from, with each one's size as it is found out; [found] are those already asked for. */
private fun chooseStream(store: Store, nav: Nav, scope: CoroutineScope, t: Title, episodes: List<Episode>, film: Boolean, art: String?, found: Deferred<List<Stream>>, back: () -> Unit = {}) {
    // A source that looks in many places takes up to half a minute: the wait is shown, and may be left.
    var job: Job? = null
    val waiting = Sheet(tr("Which stream?"), tr("Asking for its streams"), listOf(tr("Cancel") to { job?.cancel(); found.cancel(); back() }))
    // Closed with none chosen (Back, Esc, a tap beside it): the download's panel again, where it came from.
    var chosen = false
    nav.sheet = waiting
    job = scope.launch {
        val all = try { found.await() } catch (e: CancellationException) { currentCoroutineContext().ensureActive(); emptyList() }
        // A torrent through the debrid service only: peers are asked while one plays.
        val links = all.filter { it.type != "DASH" && store.torrents.saveable(it) }
        // Closed meanwhile: not wanted any more.
        if (nav.sheet !== waiting) { found.cancel(); return@launch }
        if (links.isEmpty()) { nav.sheet = null; nav.closedSheet++; store.notice = if (all.any { it.torrent }) store.torrents.unsaveable() else tr("No streams to download") }
        else {
            val named = links.distinctBy { it.name }; val bytes = mutableStateMapOf<Int, String>()
            whileShown(nav, scope, Sheet(tr("Which stream?"), null, named.map { l -> listOfNotNull(l.name, l.quality.takeIf { it > 0 && !l.name.contains("${it}p", true) }?.let { "${it}p" }).joinToString("  ·  ") to { chosen = true; store.downloads.add(t, episodes, film, art, 0, l.name) } }, streams = true, stream = { named.getOrNull(it) }, aside = { bytes[it] }), after = { if (!chosen) back() }) {
                // Each one's size, a few asked at a time, as they are in the list.
                val gate = Semaphore(4)
                named.forEachIndexed { i, l -> launch { gate.withPermit { store.streamBytes(l, 0).takeIf { it > 0 }?.let { bytes[i] = sizeText(it) } } } }
            }
        }
    }
}

/** Room kept free on the device: below it a download stops (see [Downloads]). */
private const val SPARE = 150_000_000L

/**
 * Which of it, how large, and whether it fits, in one panel, and one button that begins: its choices (the next one, the next 5,
 * those not watched…), each size with how large an episode comes to at it (the first one's, asked of its streams meanwhile), and
 * how much it all comes to against the room left. Where it won't fit, that is said before anything begins, with what would make
 * it fit: a smaller size, fewer of them, or what was watched taken away. Only over Wi-Fi is set here too. Beside the page on a
 * computer or a TV, up from the bottom of a phone.
 */
@Composable
fun BoxScope.DownloadPanel(a: DownloadAsk, nav: Nav, slide: Modifier) {
    val store = LocalStore.current; val type = LocalType.current; val all = store.downloads
    fun close() { if (nav.downloadAsk === a) { nav.downloadAsk = null; nav.closedSheet++ } }
    // Choosing them one by one, in the panel's place: Back goes back to it.
    var picking by remember { mutableStateOf(false) }
    // The subtitles' languages, chosen in the panel's place too.
    var choosingSubs by remember { mutableStateOf(false) }
    var langs by remember { mutableStateOf(downloadLangs(store.prefs)) }
    var translate by remember { mutableStateOf(store.prefs.downloadTranslate) }
    var translateFrom by remember { mutableStateOf(store.prefs.downloadTranslateFrom) }
    // The sound's languages, chosen there as well.
    var choosingSounds by remember { mutableStateOf(false) }
    var sounds by remember { mutableStateOf(downloadSounds(store.prefs)) }
    // As they were when the chooser was left: how large it comes to is asked anew then, not at each tick.
    var soundsSet by remember { mutableStateOf(sounds) }
    fun setSounds() {
        store.setPrefs { p -> p.copy(turning = p.turning.copy(downloadSounds = sounds.takeIf { it != downloadSounds(p.copy(turning = p.turning.copy(downloadSounds = null))) })) }
        soundsSet = sounds; choosingSounds = false
    }
    // Those its source has for the first one, by language, once its streams are found.
    var offered by remember { mutableStateOf<List<String>?>(a.knownInside?.let { emptyList() }) }
    // Those inside the video it would download (a Matroska file's tracks, read from its first bytes): none known where it can't be told.
    var inVideo by remember { mutableStateOf<List<String>?>(if (a.reading) emptyList() else a.knownInside) }
    // Those its source has, apart or in its video; null until both are known.
    val has = offered?.let { o -> inVideo?.let { (o + it).distinct() } }
    store.platform.BackHandler(nav.downloadAsk === a && nav.sheet == null) { if (picking) picking = false else if (choosingSubs) choosingSubs = false else if (choosingSounds) setSounds() else close() }
    var pick by remember { mutableIntStateOf(a.chosen) }
    // Fewer than the choice holds, to fit.
    var most by remember { mutableStateOf<Int?>(null) }
    // Those chosen one by one, by their data, where they are.
    var custom by remember { mutableStateOf<Set<String>?>(null) }
    val list = custom?.let { c -> a.pool.filter { it.data in c } } ?: a.choices[pick].second.let { l -> most?.let { l.take(it) } ?: l }
    var wanted by remember { mutableIntStateOf(store.prefs.downloadSize.takeIf { it in sizes } ?: 0) }
    // How large one comes to at each size (the first one's), or a chapter; found out meanwhile.
    val each = remember { mutableStateMapOf<Int, Long>() }
    // The stream each size would be downloaded from, as [Downloads] picks it.
    val from = remember { mutableStateMapOf<Int, Stream>() }
    // The heights inside each list of streams (HLS) among them, by its address; none where it couldn't be read.
    val inside = remember { mutableStateMapOf<String, List<Int>>() }
    // The sounds' languages inside each of those lists, by its address.
    val insideSounds = remember { mutableStateMapOf<String, List<String>>().apply { putAll(a.knownSounds) } }
    // Which file each size leads to is known (or can't be): until then no rows, rather than four that become two.
    var sorted by remember { mutableStateOf(a.reading) }
    // The sizes given a row: one that leads to the file the size above it does is that row's (a source of 2160p alone has one
    // row, or two where a smaller file of it is there), and is shown chosen with it. A list of streams (HLS) has its sizes
    // inside it, the size choosing among them: a row for each it really has (one alone, where it is of one picture), or all where it couldn't be read.
    fun heightOf(s: Int) = from[s]?.takeIf { it.type == "M3U8" }?.let { inside[it.url] }?.let { fitHeight(it, s) }
    val rows = sizes.filterIndexed { i, s -> i == 0 || from[s].let { it == null || it.type == "M3U8" && (heightOf(s) == null || heightOf(s) != heightOf(sizes[i - 1])) || it.url != from[sizes[i - 1]]?.url || it.name != from[sizes[i - 1]]?.name } }
    fun rowOf(s: Int) = rows.lastOrNull { sizes.indexOf(it) <= sizes.indexOf(s) } ?: s
    // Each by the quality it really downloads, where that is known (a source of 2160p and 1440p alone: 4K, and 1080p is 1440p); two of one name keep their own.
    // A list's by the height inside it where that is a usual one (a wide film's 816 isn't a name anyone knows); where it says none, by its source's word.
    fun real(s: Int): String? {
        val f = from[s] ?: return null
        if (f.type != "M3U8") return f.quality.takeIf { it > 0 && (s == 0 || it > s) }?.let(::heightName)
        val h = heightOf(s) ?: return null
        return (if (h > 0) h.takeIf { it in USUAL } else f.quality.takeIf { it > 0 && (s == 0 || it > s) })?.let(::heightName)
    }
    fun rowName(s: Int) = real(s)?.takeIf { n -> rows.none { it != s && (real(it) ?: "${it}p") == n } } ?: if (s == 0) tr("Best") else "${s}p"
    // Of a source's files of one quality, the smallest or the largest: asked only where a quality has files of different sizes.
    var larger by remember { mutableStateOf(store.prefs.downloadLarger) }
    var sizesDiffer by remember { mutableStateOf(false) }
    fun differ(l: List<Stream>) = l.filter { !it.torrent && it.type != "M3U8" }.groupBy { it.quality }.values.any { g -> g.mapNotNull { gigabytesIn(it.name) }.distinct().size > 1 }
    var measured by remember { mutableStateOf(false) }
    val first = a.choices[a.chosen].second[0]
    val found = remember { if (a.reading) null else store.scope.async { try { store.linksSoon(a.t, first.data).also { got -> offered = got.subtitles.mapNotNull { spokenIn(it.lang) }.distinct() }.links } catch (e: CancellationException) { throw e } catch (_: Throwable) { offered = emptyList(); emptyList() } } }
    LaunchedEffect(larger, soundsSet) {
        a.known?.let { each.putAll(it); inside.putAll(a.knownHeights); a.knownFrom?.let { f -> from.putAll(f); sizesDiffer = differ(f.values.toList()) }; sorted = true; measured = true; return@LaunchedEffect }
        if (!a.reading) { sorted = false; measured = false; from.clear(); each.clear() }
        try {
            if (a.reading) withTimeoutOrNull(40_000) { store.chapterBytes(a.t, first) }?.takeIf { it > 0 }?.let { each[0] = it }
            else {
                val able = found!!.await().filter { it.type != "DASH" && (if (it.torrent) store.torrents.saveable(it) else it.url.startsWith("http")) }
                // The stream each size would be downloaded from (as [Downloads] picks it), at that size.
                sizesDiffer = differ(able)
                for (s in sizes) ranked(able, s, sound = soundsOf(store.prefs), files = if (larger) 1 else -1).firstOrNull()?.let { from[s] = it }
                kotlinx.coroutines.coroutineScope { for (f in from.values.filter { it.type == "M3U8" && !it.torrent && it.url !in inside }.distinctBy { it.url }) launch {
                    try { withTimeoutOrNull(10_000) { store.platform.listInside(f) }?.let { inside[f.url] = it.heights; insideSounds[f.url] = it.sounds } } catch (e: CancellationException) { throw e } catch (_: Throwable) {}
                } }
                sorted = true
                kotlinx.coroutines.coroutineScope { for (s in sizes) from[s]?.let { f -> launch { store.streamBytes(f, s, soundsSet).takeIf { it > 0 }?.let { each[s] = it } } } }
            }
        } catch (e: CancellationException) { throw e } catch (_: Throwable) {}
        sorted = true; measured = true
    }
    LaunchedEffect(Unit) {
        if (a.reading || a.knownInside != null) return@LaunchedEffect
        val s = try { ranked(found!!.await().filter { it.type == "VIDEO" && !it.torrent && it.url.startsWith("http") }, wanted, sound = soundsOf(store.prefs), files = if (larger) 1 else -1).firstOrNull() } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
        inVideo = if (s == null) emptyList() else try { withTimeoutOrNull(20_000) { store.platform.streamHead(s, 2_000_000) }?.let(::mkvSubtitles).orEmpty() } catch (e: CancellationException) { throw e } catch (_: Throwable) { emptyList() }
    }
    var choosing by remember { mutableStateOf(false) }
    DisposableEffect(Unit) { onDispose { if (!choosing) found?.cancel() } }
    // The room left where downloads are kept, found again as downloads are taken away.
    var free by remember { mutableLongStateOf(-1L) }
    val done = all.all.count { it.state == Saved2.Done }
    LaunchedEffect(done) { a.knownFree?.let { free = it; return@LaunchedEffect }; free = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { (store.platform.places().firstOrNull { it.path == store.prefs.downloadPlace } ?: store.platform.homePlace())?.let { store.platform.freeBytes(it.path) } ?: -1 } }
    val key = if (a.reading) 0 else wanted
    fun need(s: Int, n: Int = list.size) = each[if (a.reading) 0 else s]?.let { it * n }
    val total = need(key)
    val room = if (free >= 0) (free - SPARE).coerceAtLeast(0) else -1
    val short = total != null && room >= 0 && total > room
    // What was watched and is downloaded: room to be had.
    val watched = all.all.filter { d -> d.state == Saved2.Done && d.song == null && store.marks(d.title)[d.episode.id] == 1f }
    val go = remember { FocusRequester() }
    LaunchedEffect(Unit) { go.take() }
    fun begin() {
        if (!a.reading) store.setPrefs { it.copy(downloadSize = wanted, downloadLarger = larger) }
        if (list.isEmpty()) return
        store.downloads.add(a.t, list, a.film, a.art, if (a.reading) 0 else wanted, langs = if (a.reading) null else langs, translate = translate, larger = larger, translateFrom = translateFrom,
            readIn = store.downloads.readInFor(a.t), sounds = if (a.reading) null else sounds)
        close()
    }
    // The one it would be downloaded from: a video that is one file has all its sound in it, whatever is chosen; else the languages it has, where it says.
    val of = from[rowOf(wanted)]?.takeIf { sorted }
    val oneFile = of != null && of.type == "VIDEO" && of.audio.isEmpty()
    val heard = of?.let { s -> if (s.audio.isNotEmpty()) s.audio.map { it.lang } else insideSounds[s.url] }?.filter { it.isNotBlank() }?.map { spokenIn(it) ?: it }?.distinct().orEmpty()
    Drawer(::close, slide, 420.dp, .85f, fit = true, modifier = Modifier.padding(bottom = 24.dp), arrangement = Arrangement.spacedBy(10.dp)) {
        if (picking) EpisodePicker(a.pool, custom.orEmpty(), a.reading, a.hint, { e -> all.of(a.t, e.data) != null }, { e -> store.marks(a.t)[e.id] == 1f }, { custom = it }) { picking = false }
        else if (choosingSubs) SubtitleChooser(nav, langs, has, inVideo.orEmpty(), sourceName(store, a.t), translate, translateFrom, { langs = it }, { translate = !translate }, { translateFrom = it },
            alone = { store.downloads.saveTexts(a.t, list, a.film, langs, translate, translateFrom, inVideo.orEmpty()); close() }.takeIf { list.isNotEmpty() && langs.isNotEmpty() && !all.savingTexts }) {
            // Remembered for the next download on this device; as the person's own language says while it is that and English.
            store.setPrefs { p -> p.copy(downloadSubs = langs.takeIf { it != downloadLangs(p.copy(downloadSubs = null)) }, downloadTranslate = translate, downloadTranslateFrom = translateFrom) }
            choosingSubs = false
        }
        else if (choosingSounds) SoundChooser(nav, sounds, heard, oneFile, sourceName(store, a.t), { sounds = it }) { setSounds() }
        else {
        // Its wide picture; its poster where it has no other, or is read.
        val wide = a.art?.takeIf { !a.reading && it != a.t.poster }
        MenuHead(tr("Download"), a.t.name, if (free >= 0) tr("{1} free", sizeText(free)) else null, Modifier.padding(horizontal = 24.dp)) {
            if (wide != null) Poster(a.t, MENU_WIDE.first, MENU_WIDE.second, url = wide, radius = 12.dp, or = listOf(a.t.poster)) else Poster(a.t, MENU_TALL.first, MENU_TALL.second, radius = 8.dp)
        }
        Margins(40.dp, 40.dp) { val scroll = rememberScrollState(); Column(Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(scroll).padding(horizontal = 24.dp, vertical = RING), Arrangement.spacedBy(12.dp)) {
            // A pill's own ground, as the cards': the panel is the colour pills are elsewhere, and theirs didn't show on it.
            val pill = Ink.lineAt(.45f).compositeOver(Ink.panel)
            // Which of it: one pill, its last way (Choose…) opening them one by one, again too once they are chosen so.
            if (a.choices.size > 1 || a.pool.size > 1) {
                val ways = a.choices.map { it.first } + listOfNotNull(tr("Choose…").takeIf { a.pool.size > 1 })
                SwitchLine(ways, if (custom != null) a.choices.size else pick, again = a.choices.size, ground = pill) { i ->
                    if (i < a.choices.size) { pick = i; most = null; custom = null }
                    else { if (custom == null) custom = list.map { it.data }.toSet(); most = null; picking = true }
                }
            }
            if (!a.reading) {
                // The qualities its source has, side by side, each with what it all comes to; until they are known one blank row as tall, so nothing moves.
                if (!sorted) Ghost(Modifier.fillMaxWidth().height(TILE), RoundedCornerShape(14.dp), Ink.lineAt(.6f))
                else Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).focusGroup(), Arrangement.spacedBy(8.dp)) {
                    rows.forEach { s -> SizeTile(rowName(s), need(s)?.let(::sizeText), !measured, s == rowOf(wanted), room >= 0 && (need(s) ?: 0) > room, Modifier.weight(1f).fillMaxHeight()) { wanted = s } }
                }
                if (sizesDiffer) SlidingChoice(listOf(tr("Smaller file"), tr("Larger file")), if (larger) 1 else 0, Modifier.fillMaxWidth(), ground = pill, fill = true) { larger = it == 1 }
            }
            // It won't fit: said before it begins, with what would make it.
            if (short) Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                val smaller = !a.reading && rows.drop(rows.indexOf(rowOf(wanted)) + 1).any { s -> need(s)?.let { it <= room } == true }
                Row(Modifier.padding(horizontal = 4.dp), Arrangement.spacedBy(9.dp), Alignment.CenterVertically) {
                    Icon(Icons.info, 18.dp, Ink.chili)
                    Txt(if (smaller) tr("{1} won't fit. A smaller size does", sizeText(total ?: 0)) else tr("{1} won't fit", sizeText(total ?: 0)), type.small.copy(color = Ink.chili, fontWeight = FontWeight.SemiBold), maxLines = 3)
                }
                val one = each[key]
                val fixes = listOfNotNull<MenuRow>(
                    if (one != null && one > 0 && list.size > 1) (room / one).toInt().coerceAtMost(list.size - 1).takeIf { it >= 1 }?.let { k ->
                        MenuRow(tr("Only the first {1}", k), Icons.lines, value = sizeText(one * k)) { if (custom != null) custom = list.take(k).map { it.data }.toSet() else most = k }
                    } else null,
                    if (watched.isNotEmpty()) MenuRow(tr("Remove what I watched ({1})", watched.size), Icons.bin, value = tr("Frees {1}", sizeText(watched.sumOf { it.bytes }))) {
                        nav.sheet = Sheet(tr("Remove what I watched ({1})", watched.size), tr("Frees {1}", sizeText(watched.sumOf { it.bytes })), listOf(tr("Keep it") to {}, tr("Remove it") to { all.remove(watched.map { it.id }) }))
                    } else null)
                if (fixes.isNotEmpty()) MenuCard(fixes)
            }
            if (a.reading && (a.t.type == NovelParts.KIND || a.t.type == MangaParts.KIND && store.platform.readsPictures)) TranslateTooCard(a.t, nav)
            val more = listOfNotNull<MenuRow>(
                if (!a.reading) MenuRow(tr("Audio"), PlayerIcons.audio, value = if (oneFile) tr("All in the video") else if (ALL_SOUNDS in sounds) tr("All languages") else if (sounds.isEmpty()) tr("As the video has it") else sounds.joinToString(", ") { tr(it) }, opens = true) { choosingSounds = true } else null,
                if (!a.reading) MenuRow(tr("Subtitles"), Icons.captions, value = if (langs.isEmpty()) tr("None") else langs.joinToString(", ") { tr(it) }, opens = true) { choosingSubs = true } else null,
                if (!a.reading && list.size == 1) MenuRow(tr("Stream"), Icons.lines, value = tr("Picked for you"), opens = true) { choosing = true; close(); chooseStream(store, nav, store.scope, a.t, list, a.film, a.art, found!!) { nav.downloadAsk = a } } else null,
                // Over mobile data or not, where this device has it.
                if (store.platform.hasMobile) MenuRow(tr("Only over Wi-Fi"), Icons.wifi, toggle = store.prefs.downloadWifi) { store.setPrefs { it.copy(downloadWifi = !it.downloadWifi) } } else null,
                if (a.seeKept) MenuRow(tr("See what is downloaded"), Icons.download, opens = true) { close(); nav.stack.clear(); nav.showDownloads() } else null)
            if (more.isNotEmpty()) MenuCard(more)
        } }
        Column(Modifier.padding(horizontal = 24.dp), Arrangement.spacedBy(8.dp)) {
            val n = list.size
            val what = if (a.film) tr("Download") else if (n == 1) tr("Download {1}", (if (a.reading) null else place(list[0].season, list[0].number)) ?: list[0].name ?: a.t.name) else if (a.reading) tr("Download {1} chapters", n) else tr("Download {1} episodes", n)
            Button(if (short) tr("Download anyway") else listOfNotNull(what, total?.let { sizeText(it) }).joinToString("  ·  "), null, if (short) Look.Plain else Look.Primary, Modifier.fillMaxWidth().then(if (short) Modifier.border(1.dp, Ink.line, RoundedCornerShape(24.dp)) else Modifier).focusRequester(go)) { begin() }
        }
        }
    }
}

/**
 * Episodes or chapters chosen one by one, in the download panel's place: each a tile, pressed in or out; held, then another pressed,
 * all between are chosen (as a remote holds OK). Those downloaded already are dimmed and can't be chosen; those watched have a line.
 */
@Composable
private fun ColumnScope.EpisodePicker(pool: List<Episode>, chosen: Set<String>, reading: Boolean, hint: String?, kept: (Episode) -> Boolean, seen: (Episode) -> Boolean, change: (Set<String>) -> Unit, done: () -> Unit) {
    val type = LocalType.current
    var from by remember { mutableStateOf<Int?>(null) }
    val free = remember(pool) { pool.filter { !kept(it) } }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { first.take() }
    Row(Modifier.padding(horizontal = 18.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Box(Modifier.size(40.dp).pressable(20.dp, onClick = done), Alignment.Center) { Icon(Icons.back, 20.dp) }
        Txt(if (reading) tr("Choose chapters") else tr("Choose episodes"), type.title.copy(fontSize = 20.sp, lineHeight = 25.sp), Modifier.weight(1f), maxLines = 2)
        val every = free.isNotEmpty() && free.all { it.data in chosen }
        Chip(if (every) tr("None") else tr("All"), false) { change(if (every) emptySet() else free.map { it.data }.toSet()); from = null }
    }
    Txt(tr("Hold one, then press another to choose all between"), type.small, Modifier.padding(horizontal = 24.dp), 2)
    hint?.let { Txt(it, type.small, Modifier.padding(horizontal = 24.dp), 2) }
    Margins(40.dp, 40.dp) { val grid = androidx.compose.foundation.lazy.grid.rememberLazyGridState(); androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
        androidx.compose.foundation.lazy.grid.GridCells.Adaptive(62.dp), Modifier.weight(1f, fill = false).fillMaxWidth().scrollBar(grid), grid,
        contentPadding = PaddingValues(24.dp, RING), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(pool.size, key = { pool[it].data }) { i ->
            val e = pool[i]; val there = kept(e); val on = e.data in chosen; val held = from == i
            val shape = RoundedCornerShape(10.dp); val accent = Ink.pandan; val line = Ink.mute
            Box(Modifier.then(if (i == 0) Modifier.focusRequester(first) else Modifier).fillMaxWidth().aspectRatio(1.35f)
                .pressable(10.dp, onLong = if (there) null else ({ from = i; if (!on) change(chosen + e.data) })) {
                    if (there) return@pressable
                    val f = from
                    if (f != null && f != i) { change(chosen + pool.subList(minOf(f, i), maxOf(f, i) + 1).filter { !kept(it) }.map { it.data }); from = null }
                    else { change(if (on) chosen - e.data else chosen + e.data); from = null }
                }
                .background(if (on) accent.copy(alpha = if (Ink.light) .16f else .12f) else Ink.line, shape)
                .then(if (on || held) Modifier.border(if (held) 3.dp else 2.dp, accent, shape) else Modifier)
                .drawBehind { if (seen(e)) drawRect(line, Offset(size.width * .2f, size.height - 6.dp.toPx()), Size(size.width * .6f, 2.dp.toPx())) }
                .graphicsLayer { alpha = if (there) .4f else 1f }, Alignment.Center) {
                Txt(e.number?.toString() ?: "${i + 1}", type.label.copy(fontWeight = if (on) FontWeight.Bold else FontWeight.Medium, color = if (on) Ink.ivory else Ink.ivory.copy(alpha = .85f)))
                if (on || there) Box(Modifier.align(Alignment.TopEnd).padding(4.dp).size(14.dp).background(if (there) Ink.mute else accent, CircleShape), Alignment.Center) { Icon(if (there) Icons.download else Icons.check, 9.dp, Ink.on) }
            }
        }
    } }
    Column(Modifier.padding(horizontal = 24.dp), Arrangement.spacedBy(6.dp)) {
        Txt(counted(chosen.size, if (reading) "chapter" else "episode"), type.small)
        Button(tr("Done"), null, Look.Primary, Modifier.fillMaxWidth(), onClick = done)
    }
}

/** How tall a quality's tile is, and the blank row where they will be. */
private val TILE = 64.dp

/** A quality to download, and how much it all comes to at it: in the accent when it is the one chosen, in red when that won't fit. */
@Composable
private fun SizeTile(name: String, size: String?, finding: Boolean, on: Boolean, over: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val type = LocalType.current; val shape = RoundedCornerShape(14.dp); val hue = if (over) Ink.chili else Ink.pandan
    Column(modifier.heightIn(min = TILE).pressable(14.dp, onClick = onClick).background(Ink.lineAt(.45f), shape)
        .then(if (on) Modifier.background(hue.copy(alpha = .12f), shape).border(2.dp, hue, shape) else Modifier).padding(horizontal = 4.dp, vertical = 8.dp), Arrangement.spacedBy(3.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        Txt(name, type.label.copy(fontWeight = FontWeight.Bold), maxLines = 1)
        if (size != null) Txt(size, type.small.copy(color = if (over) Ink.chili else Ink.mute), maxLines = 1)
        else if (finding) Box(Modifier.height(18.dp), Alignment.Center) { Ghost(Modifier.size(40.dp, 9.dp), on = Ink.mute.copy(alpha = .4f)) }
    }
}

/** A source's name, as its subtitles are said to be from it. */
fun sourceName(store: Store, t: Title) = store.source(t.source)?.name ?: t.source.substringAfter('/')

/** How many languages the tick list begins with; its source's others are under More languages. */
private const val LANGUAGES_SHOWN = 6

/**
 * The subtitles' languages to keep, in the download panel's place: a list to tick. The person's own first, each ticked one saying where
 * it comes from (its source, inside its video, or searched for online), then its source's others, and any other under More languages.
 * Where one isn't its source's, whether to translate it if it isn't found, and from what.
 */
@Composable
private fun ColumnScope.SubtitleChooser(nav: Nav, langs: List<String>, offered: List<String>?, inVideo: List<String>, source: String, translate: Boolean, from: String?, change: (List<String>) -> Unit, flip: () -> Unit, pickFrom: (String) -> Unit, /** Keeps them as files, without the video; null where there is nothing to keep now. */ alone: (() -> Unit)?, done: () -> Unit) {
    val type = LocalType.current; val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { first.take() }
    val has = offered.orEmpty()
    val missing = if (offered == null) emptyList() else langs.filter { it !in has }
    val base = translateBase(has, from)
    // Kept to translate from, though not ticked.
    val keptFor = base?.takeIf { translate && missing.isNotEmpty() && it !in langs }
    // Those chosen as it opened, and any added since, stay where they are when unticked: nothing jumps under the finger.
    val own = remember { mutableStateListOf<String>().apply { addAll(langs) } }
    val room = remember { (LANGUAGES_SHOWN - langs.size).coerceAtLeast(2) }
    val others = has.filter { it !in own }.sortedBy { tr(it) }.let { l -> l.filterIndexed { i, x -> i < room || x in langs || x == keptFor } }
    Row(Modifier.padding(horizontal = 24.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Box(Modifier.size(36.dp).pressable(18.dp) { done() }.background(Ink.raised, CircleShape), Alignment.Center) { Icon(Icons.back, 16.dp, Ink.ivory) }
        Txt(tr("Subtitles"), type.title.copy(fontSize = 20.sp, lineHeight = 25.sp))
    }
    Margins(40.dp, 40.dp) { val scroll = rememberScrollState(); Column(Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(scroll).padding(horizontal = 24.dp, vertical = RING), Arrangement.spacedBy(12.dp)) {
        val shown = own + others
        MenuCard(shown.mapIndexed { i, l ->
            val on = l in langs; val online = on && offered != null && l !in has
            MenuRow(tr(l), tick = on, waiting = on && offered == null, valueHue = if (online) Hue.amber else null, focus = if (i == 0) first else null,
                value = if (l == keptFor) tr("To translate from") else if (!on) null else if (online) tr("Search online") else if (l in inVideo) tr("In the video") else source) { change(if (on) langs - l else langs + l) }
        } + MenuRow(tr("More languages"), Icons.plus, opens = true, focus = if (shown.isEmpty()) first else null) {
            // Its source's others first, saying so.
            val rest = has.filter { it !in shown }.sortedBy { tr(it) }.let { l -> l + languagesOf.keys.filter { it !in shown && it !in l }.sortedBy { tr(it) } }
            nav.sheet = Sheet(tr("More languages"), null, rest.map { l -> tr(l) to { if (l !in own) own += l; change(langs + l) } }, aside = { i -> source.takeIf { rest.getOrNull(i) in has } })
        })
        // Translating, only where one may not be found.
        if (missing.any { translateCode(it) != null }) MenuCard(listOfNotNull(
            MenuRow(tr("Translate if not found"), Icons.translate, toggle = translate) { flip() },
            if (translate && base != null) MenuRow(tr("Translate from"), value = tr(base), opens = has.size > 1) {
                if (has.size > 1) { val all = has.sortedBy { tr(it) }; nav.sheet = Sheet(tr("Translate from"), null, all.map { l -> tr(l) to { pickFrom(l) } }, chosen = all.indexOf(base)) }
            } else null))
    } }
    Column(Modifier.padding(horizontal = 24.dp), Arrangement.spacedBy(8.dp)) {
        Button(tr("Done"), null, Look.Primary, Modifier.fillMaxWidth()) { done() }
        if (alone != null) Button(tr("Save only the subtitles"), Icons.download, Look.Plain, Modifier.fillMaxWidth().border(1.dp, Ink.line, RoundedCornerShape(24.dp))) { alone() }
    }
}

/**
 * The languages of the sound to keep, in the download panel's place: the video's main one, every one, or those ticked, its source's ([has])
 * saying so. A video that is [oneFile] comes with all of its own: that is said.
 */
@Composable
private fun ColumnScope.SoundChooser(nav: Nav, sounds: List<String>, has: List<String>, oneFile: Boolean, source: String, change: (List<String>) -> Unit, done: () -> Unit) {
    val type = LocalType.current; val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { first.take() }
    val every = ALL_SOUNDS in sounds; val chosen = if (every) emptyList() else sounds
    // Those chosen as it opened, and any added since, stay where they are when unticked.
    val own = remember { mutableStateListOf<String>().apply { addAll(chosen) } }
    val shown = own + has.filter { it !in own }.sortedBy { tr(it) }
    Row(Modifier.padding(horizontal = 24.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Box(Modifier.size(36.dp).pressable(18.dp) { done() }.background(Ink.raised, CircleShape), Alignment.Center) { Icon(Icons.back, 16.dp, Ink.ivory) }
        Txt(tr("Audio"), type.title.copy(fontSize = 20.sp, lineHeight = 25.sp))
    }
    Margins(40.dp, 40.dp) { val scroll = rememberScrollState(); Column(Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(scroll).padding(horizontal = 24.dp, vertical = RING), Arrangement.spacedBy(12.dp)) {
        // Above the lines: under them a television cut it off, and a remote has nothing there to go down to.
        Txt(if (oneFile) tr("This video is one file: all the audio in it is downloaded, whatever is chosen here.") else tr("Where a video has none of the languages chosen, its main audio is downloaded. More languages make a larger download."), type.small, Modifier.padding(horizontal = 4.dp), 6)
        MenuCard(listOf(
            MenuRow(tr("As the video has it"), one = sounds.isEmpty(), focus = first) { change(emptyList()) },
            MenuRow(tr("All languages"), one = every) { change(listOf(ALL_SOUNDS)) }))
        MenuCard(shown.map { l ->
            val on = l in chosen; val lacks = on && has.isNotEmpty() && l !in has
            MenuRow(tr(l), tick = on, valueHue = if (lacks) Hue.amber else null, value = if (l in has) source else if (lacks) tr("Not in this video") else null) { change(if (on) chosen - l else chosen + l) }
        } + MenuRow(tr("More languages"), Icons.plus, opens = true) {
            val rest = languagesOf.keys.filter { it !in shown }.sortedBy { tr(it) }
            nav.sheet = Sheet(tr("More languages"), null, rest.map { l -> tr(l) to { if (l !in own) own += l; change(chosen + l) } })
        })
    } }
    Column(Modifier.padding(horizontal = 24.dp)) { Button(tr("Done"), null, Look.Primary, Modifier.fillMaxWidth()) { done() } }
}

/** Shows [sheet] and does [work] while it is open; closed, [work] is stopped and [after] done. */
private fun whileShown(nav: Nav, scope: CoroutineScope, sheet: Sheet, after: () -> Unit = {}, work: suspend CoroutineScope.() -> Unit) {
    nav.sheet = sheet
    val job = scope.launch { try { work() } catch (e: CancellationException) { throw e } catch (_: Throwable) {} }
    scope.launch { snapshotFlow { nav.sheet === sheet }.first { !it }; job.cancel(); after() }
}

/** How large [s] is to keep at [most]'s height, with the [sounds] chosen ([downloadSounds]): what its name says, else asked of its server; -1 where it can't be told (a torrent's link from the debrid service isn't asked for only for this). */
suspend fun Store.streamBytes(s: Stream, most: Int, sounds: List<String> = downloadSounds(prefs)): Long {
    streamFace(s.name).bytes.takeIf { it > 0 }?.let { return it.toLong() }
    if (s.torrent || !s.url.startsWith("http")) return -1
    return try { withTimeoutOrNull(25_000) { platform.keptSize(s, most) { kind, l -> kind == "AUDIO" && wantsSound(sounds, l) } } ?: -1 } catch (e: CancellationException) { throw e } catch (_: Throwable) { -1 }
}

/**
 * A manga's or a novel's chapters translated as they download ([Turning.readDownloads]): into the reader's language, by its translator, each
 * a chip that changes it. Turned on where its reader doesn't translate yet, that is asked first, as the reader asks it ([turnTranslate]).
 */
@Composable
private fun TranslateTooCard(t: Title, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val p = store.prefs
    val manga = t.type == MangaParts.KIND
    val on = p.turning.readDownloads && store.downloads.translatesWhenRead(t)
    val shape = RoundedCornerShape(14.dp)
    Column(Modifier.fillMaxWidth().background(if (on) Ink.pandan.copy(alpha = .07f) else Ink.raised, shape).border(1.dp, if (on) Ink.pandan.copy(alpha = .35f) else Ink.raised, shape).padding(bottom = if (on) 12.dp else 0.dp), Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth().pressable(14.dp) {
            if (on) store.setPrefs { it.copy(turning = it.turning.copy(readDownloads = false)) }
            else {
                store.setPrefs { it.copy(turning = it.turning.copy(readDownloads = true)) }
                if (!store.downloads.translatesWhenRead(t)) turnTranslate(store, nav, manga)
            }
        }.padding(horizontal = 16.dp, vertical = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Txt(tr("Translate them too"), type.label, Modifier.weight(1f), 2)
            Toggle(on)
        }
        if (on) {
            FlowRow(Modifier.padding(horizontal = 16.dp).focusGroup(), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
                Chip(targetName(p), false, after = Icons.down) { chooseTarget(store, nav) }
                Chip(translatorName(store), false, after = Icons.down) { chooseTranslator(store, nav) }
            }
            val ai = ownAiOf(p, store.saved.keys)
            if (manga) Txt(tr("Each page's words are read and translated once it is downloaded: a chapter takes a few minutes."), type.small.copy(color = Hue.amber), Modifier.padding(horizontal = 16.dp), 4)
            else Txt(if (ai?.onDevice == true) tr("Each chapter is translated on this device; nothing is sent.") else if (ai != null) tr("Each chapter's words are sent to your own AI at {1}.", aiPlace(ai)) else tr("Each chapter's words are sent to Google Translate, free and without an account."), type.small, Modifier.padding(horizontal = 16.dp), 4)
            Txt(tr("Kept beside each chapter, so it reads translated with no connection."), type.small, Modifier.padding(horizontal = 16.dp), 4)
        }
    }
}

/** How large a chapter is to keep: a few of its pages fetched (as reading does, so they are there to read), the rest taken to be as large.
 *  A novel's: its words, fetched (kept a while, so its download has them), and a picture taken to be 300 KB. */
suspend fun Store.chapterBytes(t: Title, e: Episode): Long {
    if (t.type == NovelParts.KIND) return novelChapter(t, e, online = true).let { got -> if (got.isEmpty()) -1 else novelPage(t.name, "", got, emptyMap()).length.toLong() + got.count { it is Passage.Picture } * 300_000L }
    val pages = mangaPages(t, e, online = true).ifEmpty { return -1 }
    val got = listOf(pages.size / 4, pages.size / 2, pages.size * 3 / 4).distinct().mapNotNull { i ->
        try { platform.readBytes(mangaImage(t, pages[i]))?.size?.toLong()?.takeIf { it > 0 } } catch (x: CancellationException) { throw x } catch (_: Throwable) { null }
    }
    return if (got.isEmpty()) -1 else got.sum() / got.size * pages.size
}

/** What to do with one that is there, or on its way. */
fun downloadSheet(store: Store, nav: Nav, d: Download, /** From Downloads, where several can be chosen: it begins with this one. */ select: Boolean = false) {
    val all = store.downloads
    val rows = listOf(
        // The big button: played, or stopped and gone on with while it comes.
        when (d.state) {
            Saved2.Done -> if (d.reading) Doing(tr("Read"), Icons.book) { all.play(d)?.let { nav.push(it) } } else Doing(tr("Play"), Icons.play) { all.play(d)?.let { nav.push(it) } }
            Saved2.Running, Saved2.Waiting -> Doing(tr("Pause"), Icons.pause) { all.pause(d.id) }
            Saved2.Paused -> Doing(tr("Go on"), Icons.play) { all.resume(d.id) }
            Saved2.Failed -> Doing(tr("Try again"), Icons.refresh) { all.resume(d.id) }
        },
        if (d.state == Saved2.Done && !d.reading && d.song == null && d.spoken == null) Doing(tr("Subtitles"), Icons.captions) { nav.push(Screen.DownloadSubtitles(d.id)) } else null,
        // A chapter here not translated into the reader's language yet (or not all of it): translated now, kept beside it.
        if (d.state == Saved2.Done && d.reading && !d.translating && (d.novel || store.platform.readsPictures) && (d.saidIn != translateTarget(store.prefs) || d.unsaid > 0))
            Doing(tr("Translate it"), Icons.translate) { if (store.downloads.translatesWhenRead(d.title)) all.translateKept(d.id, translateTarget(store.prefs)) else turnTranslate(store, nav, d.manga) } else null,
        d.path?.takeIf { d.state == Saved2.Done && store.platform.opensElsewhere(it) }?.let { p -> Doing(tr("Open in another app"), Icons.elsewhere) { if (!store.platform.openElsewhere(p, if (d.film) d.title.name else d.label)) store.notice = tr("No app here can open it") } },
        whereOf(d)?.takeIf { store.platform.showsWhere(it) }?.let { p -> Doing(tr("Show in folder"), Icons.folder) { showWhere(store, p) } },
        if (d.found && d.song == null) Doing(tr("Which title is it?"), Icons.search, 2) { nav.push(Screen.WhichTitle(d.title)) } else null,
        // One known by its folder's name alone has no page.
        if (d.title.source == DIRECT && !d.title.spoken) null else Doing(detailsWord(if (d.title.spoken) novelOf(d.title) else d.title), Icons.info, 2) { nav.push(Screen.DetailsOf(d.title)) },
        if (select) Doing(tr("Select"), Icons.selectAll, 2) { nav.downloadsPicked = setOf(d.id) } else null,
        Doing(tr("Remove it"), Icons.bin, danger = true) { all.remove(listOf(d.id)) },
    )
    val (w, h) = MENU_WIDE
    nav.sheet = menuOf(d.song?.title ?: if (d.film) d.title.name else d.label, listOfNotNull(tr("Film").takeIf { d.film && d.title.isFilm && d.state == Saved2.Done }, said(d)).joinToString("  ·  "), rows, main = true,
        over = if (d.song != null) d.song.artist else d.title.name.takeIf { !d.film }) {
        if (d.song != null) Art(d.song.title, d.song.art ?: d.art, 56.dp, radius = 10.dp)
        else if (d.film || d.reading || d.art == null) posterArt(d.title)()
        else Poster(d.title.copy(name = ""), w, h, url = d.art, radius = 12.dp, or = listOf(d.title.poster))
    }
}

/** Where [d] is to show in a file manager: its file, else its folder (a chapter's pages, one on its way). */
private fun whereOf(d: Download): String? = d.path ?: d.pages.firstOrNull() ?: d.dir.takeIf { it.isNotEmpty() && !d.loose }
/** The folder [list]'s files are in together, their title's ("Anime/One Piece"); null where they aren't in one. */
private fun titleFolder(list: List<Download>): String? = list.map { if (it.film && !it.loose) it.dir else it.dir.substringBeforeLast('/') }.distinct().singleOrNull()?.takeIf { it.isNotEmpty() }
/** [path] shown in the file manager; where it can't open there, where it is copied and said. */
private fun showWhere(store: Store, path: String) {
    if (store.platform.showWhere(path)) return
    val folder = if (store.platform.folderThere(path) && !store.platform.fileThere(path)) path else path.substringBeforeLast('/')
    store.platform.copy(folder); store.notice = tr("Its folder is copied: {1}", folder)
}

fun said(d: Download): String = when (d.state) {
    Saved2.Waiting -> d.why ?: tr("Waiting")
    Saved2.Running -> if (d.spoken != null) listOfNotNull(d.why, "${(d.part * 100).toInt()}%", sizeText(d.bytes).takeIf { d.bytes > 0 }).joinToString("  ·  ") else listOfNotNull("${(d.part * 100).toInt()}%", if (d.bytes > 0) (if (d.total > 0) "${sizeText(d.bytes)} / ${sizeText(d.total)}" else sizeText(d.bytes)) else tr("Asking for streams")).joinToString("  ·  ")
    Saved2.Paused -> tr("Paused") + if (d.part > 0) "  ·  ${(d.part * 100).toInt()}%" else ""
    Saved2.Failed -> d.why ?: tr("It stopped")
    Saved2.Done -> listOfNotNull(d.quality.takeIf { it > 0 }?.let { "${it}p" }, d.path?.takeIf { d.packed }?.substringAfterLast('.')?.uppercase(), sizeText(d.bytes), translatedSaid(d)).joinToString("  ·  ")
}

/** How a chapter's translation is going, or went: page by page, the language it is in, what couldn't be; null where it isn't translated. */
fun translatedSaid(d: Download): String? = when {
    d.readIn == null -> null
    d.translating -> if (d.manga && d.toTurn > 0) tr("Translating page {1} of {2}", (d.turned + 1).coerceAtMost(d.toTurn), d.toTurn) else tr("Translating…")
    d.unsaid > 0 -> if (d.novel) tr("Only part of it could be translated") else tr("{1} couldn't be translated", counted(d.unsaid, "page"))
    d.toTurn == 0 && d.manga -> null
    else -> tr("Translated into {1}", translateLanguages[d.saidIn] ?: d.saidIn.orEmpty())
}

/** A title that is ready: its poster with how many, its name, how large and how much was watched. Pressed, a film plays and a show opens. */
@Composable
internal fun ReadyTile(g: List<Download>, film: Boolean, modifier: Modifier = Modifier, onLong: () -> Unit, /** What is pressed itself: where a remote comes back to. */ at: Modifier = Modifier, /** While choosing: whether it is. */ chosen: Boolean? = null, onClick: () -> Unit) {
    val store = LocalStore.current; val tv = store.platform.isTv; val type = LocalType.current; val t = g[0].title
    val manga = t.read || t.spoken
    val watched = if (t.spoken) 0 else g.count { store.marks(t)[it.episode.id] == 1f }
    val many = if (film) tr("Film") else counted(g.size, if (manga) "chapter" else if (t.type == MUSIC) "song" else "episode")
    val lift = rememberCardLift()
    // A remote's ring is round the picture; a finger or a mouse presses the words too.
    val press = at.fillMaxWidth().pressable(if (tv) 10.dp else 12.dp, picture = lift, onLong = onLong, onClick = onClick)
    Column(modifier.fillMaxWidth().then(if (tv) Modifier else press), Arrangement.spacedBy(4.dp)) {
        BoxWithConstraints((if (tv) press.semantics { contentDescription = t.name } else Modifier.fillMaxWidth()).lifted(lift, 10.dp)) {
            val w = maxWidth; val h = w * 1.5f
            Poster(t, w, h, radius = 10.dp)
            // How much of it was watched, along its foot.
            if (!film && watched > 0) Box(Modifier.align(Alignment.BottomStart).padding(8.dp).fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)).background(Ink.ivory.copy(alpha = .25f))) {
                Box(Modifier.fillMaxWidth(watched / g.size.toFloat()).fillMaxHeight().background(Ink.pandan))
            }
            if (chosen != null) { if (chosen) Box(Modifier.size(w, h).border(3.dp, Ink.pandan, RoundedCornerShape(10.dp))); Box(Modifier.align(Alignment.TopEnd).padding(7.dp)) { PickMark(chosen, 26.dp) } }
            if (film) Box(Modifier.align(Alignment.BottomEnd).padding(8.dp).size(28.dp).background(Ink.base.copy(alpha = .7f), CircleShape), Alignment.Center) { Icon(Icons.play, 13.dp, Ink.pandan) }
        }
        Txt(t.name, type.label, maxLines = 2)
        Txt(listOfNotNull(many, sizeText(g.sumOf { it.bytes }), if (!film && watched > 0) (if (manga) tr("{1} read", watched) else tr("{1} watched", watched)) else null).joinToString("  ·  "), type.small, maxLines = 2)
    }
}

/** Downloads that come by themselves: the next ones kept ready, what was watched taken away, over Wi-Fi only. The same as Settings → Downloads. */
@Composable
internal fun AutoCard(modifier: Modifier = Modifier) {
    val store = LocalStore.current; val type = LocalType.current; val p = store.prefs
    Column(modifier.fillMaxWidth().focusGroup(), Arrangement.spacedBy(10.dp)) {
        Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            Txt(tr("Keep the next ones ready"), type.body)
            Txt(tr("As an episode you downloaded is watched, this many after it download too"), type.small, maxLines = 3)
            Row(Modifier.bleed(RING).horizontalScroll(rememberScrollState()).focusGroup().padding(RING), Arrangement.spacedBy(8.dp)) {
                for (n in listOf(0, 1, 2, 3, 5)) Chip(if (n == 0) tr("Off") else "$n", p.downloadsAhead == n) { store.setPrefs { it.copy(downloadsAhead = n) } }
            }
        }
        // In a panel, on a card as every menu's lines are.
        MenuCard(listOfNotNull(
            MenuRow(tr("Remove what is watched"), Icons.checks, tr("As the next episode begins, or at its end"), toggle = p.downloadsGo) { store.setPrefs { it.copy(downloadsGo = !it.downloadsGo) } },
            if (store.platform.hasMobile) MenuRow(tr("Only over Wi-Fi"), Icons.wifi, toggle = p.downloadWifi) { store.setPrefs { it.copy(downloadWifi = !it.downloadWifi) } } else null))
    }
}

/** What to do with all of a title's. */
internal fun titleSheet(store: Store, nav: Nav, t: Title, ids: List<String>, select: Boolean = false) {
    val all = store.downloads; val mine = all.all.filter { it.id in ids }
    // A film is the one file: all that can be done with it, to play it first.
    mine.singleOrNull()?.takeIf { it.film }?.let { return downloadSheet(store, nav, it, select) }
    val read = mine.count { store.marks(t)[it.episode.id] == 1f }
    nav.sheet = menuOf(t.name, listOfNotNull(counted(mine.size, if (t.read) "chapter" else if (t.type == MUSIC) "song" else "episode"), sizeText(mine.sumOf { it.bytes }), if (read > 0) (if (t.read) tr("{1} read", read) else tr("{1} watched", read)) else null).joinToString("  ·  "), listOf(
        if (all.foundOf(t)) Doing(tr("Which title is it?"), Icons.search) { nav.push(Screen.WhichTitle(t)) } else null,
        if (t.source == DIRECT && !t.spoken) null else Doing(detailsWord(if (t.spoken) novelOf(t) else t), Icons.info) { nav.push(Screen.DetailsOf(t)) },
        titleFolder(mine)?.takeIf { store.platform.showsWhere(it) }?.let { f -> Doing(tr("Show in folder"), Icons.folder) { showWhere(store, f) } },
        if (select) Doing(tr("Select"), Icons.selectAll) { nav.downloadsPicked = ids.toSet() } else null,
        mine.filter { d -> d.state == Saved2.Done && store.marks(t)[d.episode.id] == 1f }.takeIf { it.isNotEmpty() && it.size < mine.size }?.let { w -> Doing(tr("Remove what I watched ({1})", w.size), Icons.checks, danger = true) { all.remove(w.map { it.id }) } },
        Doing(if (mine.size > 1) tr("Remove all {1}", mine.size) else tr("Remove it"), Icons.bin, danger = true) { all.remove(ids) },
    ), art = posterArt(t))
}

/** One episode or film: pressed it plays, or pauses and goes on while it comes. */
@Composable
fun DownloadRow(d: Download, named: Boolean, nav: Nav, modifier: Modifier = Modifier, /** One of several that can be chosen ([Nav.downloadsPicked]). */ select: Boolean = false, onPress: () -> Unit) {
    val store = LocalStore.current; val type = LocalType.current; val all = store.downloads; val t = d.title
    val done = d.state == Saved2.Done; val seen = store.marks(t)[d.episode.id] == 1f
    val chosen = if (select) nav.downloadsPicked?.contains(d.id) else null
    fun press() { if (chosen != null) return nav.pickDownloads(listOf(d.id)); onPress(); when (d.state) { Saved2.Done -> all.play(d)?.let { nav.push(it) }; Saved2.Running, Saved2.Waiting -> if (store.platform.isTv) downloadSheet(store, nav, d) else all.pause(d.id); else -> all.resume(d.id) } }
    Row(modifier.fillMaxWidth().pressable(14.dp, onLong = { if (chosen != null) press() else { onPress(); downloadSheet(store, nav, d, select) } }) { press() }.background(Ink.raised, RoundedCornerShape(14.dp))
        .padding(start = 14.dp, end = if (store.platform.isTv) 14.dp else 6.dp, top = 10.dp, bottom = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Icon(if (done) (if (seen) Icons.check else Icons.play) else if (d.state == Saved2.Running) Icons.download else if (d.state == Saved2.Failed) Icons.close else Icons.pause, 17.dp, if (d.state == Saved2.Failed) Ink.chili else if (done || d.state == Saved2.Running) Ink.pandan else Ink.mute)
        // A song's picture beside it.
        d.song?.let { s -> (s.art ?: d.art)?.let { a -> Poster(t, 44.dp, 44.dp, url = a, radius = 8.dp) {} } }
        Column(Modifier.weight(1f)) {
            if (named && !d.film && d.song == null) Txt(t.name, type.small, maxLines = 1)
            // A song: its name, and its artist beneath.
            Txt(d.song?.title ?: if (d.film) t.name else d.label, if (seen) type.label.copy(color = Ink.mute) else type.label, maxLines = if (d.song != null) 2 else Int.MAX_VALUE)
            d.song?.artist?.let { Txt(it, type.small.copy(color = Ink.ivory.copy(alpha = .8f)), maxLines = 1) }
            if (!done) DownloadBar(d, Modifier.padding(top = 7.dp, bottom = 3.dp))
            // Here, and being translated: a second bar, how many of its pages are.
            else if (d.translating) DownloadBar(d.copy(state = Saved2.Running, part = if (d.toTurn > 0) d.turned.toFloat() / d.toTurn else 0f), Modifier.padding(top = 7.dp, bottom = 3.dp))
            // How far, and beside it how fast and how long it has to go.
            Row(Modifier.padding(top = 2.dp), Arrangement.spacedBy(10.dp)) {
                Txt(said(d), type.small.copy(color = if (d.state == Saved2.Failed) Ink.chili else if (done && d.unsaid > 0) Hue.amber else Ink.mute), Modifier.weight(1f), 2)
                paceText(all, d)?.let { Txt(it, type.small, maxLines = 2) }
            }
            // Its subtitles, pressed to see and change them.
            if (chosen == null && done && !d.reading && d.song == null && d.spoken == null) TextsLine(d) { onPress(); nav.push(Screen.DownloadSubtitles(d.id)) }
            // Stopped: another stream than the one that stopped it, which is what most often brings it in.
            if (chosen == null && d.state == Saved2.Failed && d.from != null && !d.reading && d.song == null) Chip(tr("Try another stream"), false, Modifier.padding(top = 8.dp).border(1.dp, Ink.line, RoundedCornerShape(18.dp)), icon = Icons.refresh, iconTint = Ink.pandan) { onPress(); all.another(d.id) }
        }
        if (chosen != null) Box(Modifier.size(40.dp), Alignment.Center) { PickMark(chosen, 26.dp) }
        else if (!store.platform.isTv) {
            if (!done) Box(Modifier.pressable(20.dp) { if (d.state == Saved2.Running || d.state == Saved2.Waiting) all.pause(d.id) else all.resume(d.id) }.size(40.dp), Alignment.Center) { Icon(if (d.state == Saved2.Running || d.state == Saved2.Waiting) Icons.pause else Icons.play, 16.dp, Ink.ivory) }
            Box(Modifier.pressable(20.dp) { nav.sheet = Sheet(tr("Remove {1}?", if (d.film) t.name else d.label), null, listOf(tr("Keep it") to {}, tr("Remove it") to { all.remove(listOf(d.id)) })) }.size(40.dp), Alignment.Center) { Icon(Icons.bin, 17.dp, Ink.mute) }
        }
    }
}

/** A stream whose subtitles are drawn into its picture, as its name says ("Hardsub"). */
fun hardSubbed(name: String?) = name != null && Regex("(?i)hard\\W?subs?\\b|hardcoded").containsMatchIn(name)

/** What subtitles a downloaded one has, in a line that opens them; none, in amber. */
@Composable
private fun TextsLine(d: Download, onClick: () -> Unit) {
    val type = LocalType.current; val store = LocalStore.current
    // Those chosen (a language kept only to translate from isn't said), else all it has.
    val names = (d.texts.map { it.lang } + d.inside.orEmpty()).distinct().let { all -> d.langs?.let { c -> all.filter { it in c }.ifEmpty { all } } ?: all }
    val burnt = names.isEmpty() && hardSubbed(d.from)
    val doing = store.downloads.translating[d.id]
    // What couldn't be had, and what is being made: in amber after them.
    val short = d.missing.filter { it !in names && it != doing?.first }
    val hue = if (names.isEmpty() && !burnt) Hue.amber else Ink.ivory
    if (names.isNotEmpty() && (short.isNotEmpty() || doing != null)) Row(Modifier.padding(top = 8.dp).pressable(9.dp, onClick = onClick).background(Ink.ivory.copy(alpha = .08f), RoundedCornerShape(9.dp)).padding(horizontal = 9.dp, vertical = 5.dp), Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
        Icon(Icons.captions, 15.dp, Ink.ivory)
        Txt(androidx.compose.ui.text.buildAnnotatedString {
            append(names.joinToString("  ·  ") { tr(it) })
            pushStyle(androidx.compose.ui.text.SpanStyle(color = Hue.amber)); run {
                for (l in short) append("  ·  " + tr("{1} not found", tr(l)))
                doing?.let { (l, p) -> append("  ·  " + tr("{1}: translating, {2}%", tr(l), (p * 100).toInt())) }
            }; pop()
        }, type.small.copy(color = Ink.ivory), maxLines = 1)
    } else Row(Modifier.padding(top = 8.dp).pressable(9.dp, onClick = onClick).background(hue.copy(alpha = if (hue == Ink.ivory) .08f else .14f), RoundedCornerShape(9.dp)).padding(horizontal = 9.dp, vertical = 5.dp), Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
        Icon(Icons.captions, 15.dp, hue)
        Txt(when { names.isNotEmpty() -> names.joinToString("  ·  ") { tr(it) }; burnt -> tr("Subtitles in the picture"); else -> tr("No subtitles") }, type.small.copy(color = hue), maxLines = 1)
    }
}

/** One title's downloaded episodes. */
@Composable
fun DownloadedScreen(s: Screen.Downloaded, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val edge = if (wide) 56.dp else 20.dp
    val mine = store.downloads.all.filter { it.title.key == s.title.key }.sortedWith(compareBy({ it.season ?: 1 }, { it.number ?: 0 }))
    LaunchedEffect(mine.isEmpty()) { if (mine.isEmpty()) nav.pop() }
    val first = remember { FocusRequester() }; val back = remember { FocusRequester() }
    if (store.platform.keys) LaunchedEffect(Unit) { if (s.opened == null || !back.take()) first.take() }
    Column(Modifier.fillMaxSize().ground().clearOfTop().padding(top = 28.dp)) {
        PageName(s.title.name, nav, Modifier.padding(horizontal = edge))
        Txt(listOf(counted(mine.size, if (s.title.read || s.title.spoken) "chapter" else if (s.title.type == MUSIC) "song" else "episode"), sizeText(mine.sumOf { it.bytes }), s.title.source.substringAfter('/').takeIf { s.title.source != DIRECT }).filterNotNull().joinToString("  ·  "), type.small, Modifier.padding(start = edge, end = edge, top = 6.dp))
        // On lines of their own where they don't fit along (Tamil's).
        FlowRow(Modifier.padding(start = edge, end = edge, top = 12.dp, bottom = 12.dp).focusGroup(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // YouTube's folder is no title to show: its playlist in Music is.
            if (s.title.url == YOUTUBE_FOLDER) Chip(tr("Open it in Music"), false) { nav.push(Screen.OwnMusic(YOUTUBE_LIST)) }
            else if (s.title.source != DIRECT || s.title.spoken) Chip(detailsWord(if (s.title.spoken) novelOf(s.title) else s.title), false) { nav.push(Screen.DetailsOf(s.title)) }
            if (store.downloads.foundOf(s.title)) Chip(tr("Which title is it?"), false) { nav.push(Screen.WhichTitle(s.title)) }
            titleFolder(mine)?.takeIf { store.platform.showsWhere(it) }?.let { f -> Chip(tr("Show in folder"), false, icon = Icons.folder) { showWhere(store, f) } }
            if (mine.size > 1) Chip(tr("Select"), nav.downloadsPicked != null, icon = Icons.selectAll) { nav.downloadsPicked = if (nav.downloadsPicked == null) emptySet() else null }
            Chip(if (mine.size > 1) tr("Remove all {1}", mine.size) else tr("Remove it"), false) { titleSheet(store, nav, s.title, mine.map { it.id }) }
        }
        DownloadPickBar(nav, mine, Modifier.padding(start = edge, end = edge, bottom = 10.dp), first)
        Margins(60.dp, 110.dp) { val barred = androidx.compose.foundation.lazy.grid.rememberLazyGridState(); androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
            androidx.compose.foundation.lazy.grid.GridCells.Adaptive(if (wide) 360.dp else 420.dp), Modifier.fillMaxSize().focusGroup().scrollBar(barred), barred,
            contentPadding = PaddingValues(edge, 4.dp, edge, 120.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(mine, key = { it.id }) { d -> DownloadRow(d, false, nav, (if (s.opened == d.id) Modifier.focusRequester(back) else if (d === mine[0]) Modifier.focusRequester(first) else Modifier), true) { s.opened = d.id } }
        } }
    }
}

/** Beside an episode: how its download is doing. */
@Composable
fun KeptMark(t: Title, e: Episode) {
    val store = LocalStore.current
    val now by remember(t.key, e.data) { derivedStateOf { store.downloads.of(t, e.data)?.let { it.state to (it.part * 100).toInt() / 100f } } }
    when (now?.first) {
        null -> {}
        Saved2.Done -> Icon(Icons.download, 14.dp, Ink.pandan)
        Saved2.Failed -> Icon(Icons.download, 14.dp, Ink.chili)
        Saved2.Waiting -> Icon(Icons.download, 14.dp, Ink.mute)
        // On its way: how far, round its mark.
        Saved2.Running, Saved2.Paused -> Box(Modifier.size(22.dp).downloadRing(now!!.first, now!!.second, 2.5.dp), Alignment.Center) { Icon(if (now!!.first == Saved2.Paused) Icons.pause else Icons.download, 10.dp, if (now!!.first == Saved2.Running) Ink.pandan else Ink.mute) }
    }
}

/** Those of [list] watched to the end: what can go. */
internal fun watchedDownloads(store: Store, list: List<Download>) = list.filter { d -> d.state == Saved2.Done && d.song == null && store.marks(d.title)[d.episode.id] == 1f }

/** What [list] takes, by what it is, each with its colour: those watched ([seen]) apart, last. */
internal fun roomParts(store: Store, list: List<Download>, seen: List<Download>): List<Triple<String, Color, Long>> {
    val rest = list - seen.toSet()
    return listOf(
        Triple(tr("Shows"), Ink.pandan, rest.filter { !it.film && !it.reading && it.song == null && it.spoken == null }.sumOf { it.bytes }),
        Triple(tr("Films"), Color(0xFF7FA8FF), rest.filter { it.film }.sumOf { it.bytes }),
        Triple(tr("Manga"), Color(0xFFF28AC0), rest.filter { it.manga }.sumOf { it.bytes }),
        Triple(tr("Novels"), Color(0xFFFFC36B), rest.filter { it.novel }.sumOf { it.bytes }),
        Triple(tr("Audiobooks"), Color(0xFF5CC9C1), rest.filter { it.spoken != null }.sumOf { it.bytes }),
        Triple(tr("Music"), Color(0xFFB49BFF), rest.filter { it.song != null }.sumOf { it.bytes }),
        Triple(tr("Already watched"), Ink.mute, seen.sumOf { it.bytes }),
    ).filter { it.third > 0 }
}

/** Asks, and takes away what was watched. */
internal fun removeWatched(store: Store, nav: Nav, seen: List<Download>) {
    nav.sheet = Sheet(tr("Remove what I watched ({1})", seen.size), tr("Frees {1}", sizeText(seen.sumOf { it.bytes })), listOf(tr("Keep it") to {}, tr("Remove it") to { store.downloads.remove(seen.map { it.id }) }))
}

/** How fast [d] comes and how long it has to go ("8.4 MB/s  ·  6 min left"); null while that isn't known. */
fun paceText(all: Downloads, d: Download): String? {
    val r = all.rate(d); if (r <= 0) return null
    return listOfNotNull(paceOf(r), leftText(all.left(d))).joinToString("  ·  ")
}
/** A download's speed, a tenth at most ("8.4 MB/s"). */
fun paceOf(bytes: Long): String {
    if (bytes < 1_000_000) return tr("{1} KB/s", (bytes / 1000).toString())
    val n = (bytes + 50_000) / 100_000
    return tr("{1} MB/s", if (n % 10 == 0L) "${n / 10}" else "${n / 10}.${n % 10}")
}
/** A time to go, in whole minutes, rounded up; null where it isn't known. */
fun leftText(ms: Long): String? {
    if (ms < 0) return null
    val m = ((ms + 59_999) / 60_000).coerceAtLeast(1)
    return if (m >= 60) tr("{1} left", tr("{1} h {2} min", m / 60, m % 60)) else tr("{1} min left", m)
}

/**
 * What is downloading, from any of the tabs' pages but Downloads' own: what it is, how far all of it has come, how fast and how
 * long it has to go, a hairline along its foot. Pressed, Downloads open; its button pauses them all; swiped away, it stays away till another begins. Not a place for a remote to go:
 * Library has them.
 */
@Composable
fun DownloadsPill(nav: Nav, modifier: Modifier = Modifier) {
    val all = LocalStore.current.downloads
    val running = all.all.filter { (it.state == Saved2.Running || it.state == Saved2.Waiting) && it.id !in all.away }
    // The person's own downloads in the bar; songs fetched by themselves from what the other devices have, a card a moment, then a ring.
    val going = running.filter { !it.quiet }
    if (going.isNotEmpty()) {
        DownloadsBar(going, going.sumOf { all.rate(it) }, modifier.swipeAway(Unit) { all.away = running.map { it.id }.toSet() }, { nav.stack.clear(); nav.showDownloads() }) { all.pauseAll() }
        return
    }
    val fetched = running.filter { it.quiet }
    if (fetched.isEmpty()) return
    val ids = fetched.map { it.id }.toSet()
    var card by remember { mutableStateOf(false) }
    LaunchedEffect(ids) { if ((ids - all.toldOf).isNotEmpty()) { all.toldOf = all.toldOf + ids; card = true } }
    LaunchedEffect(card) { if (card) { delay(4000); card = false } }
    val open = { nav.push(Screen.OwnMusic(DOWNLOADED)) }
    val part by animateFloatAsState((fetched.sumOf { it.part.toDouble() } / fetched.size).toFloat().coerceIn(0f, 1f), tween(450))
    Box(modifier.fillMaxWidth(), Alignment.BottomEnd) {
        androidx.compose.animation.AnimatedContent(card, transitionSpec = { androidx.compose.animation.fadeIn(tween(220)) togetherWith androidx.compose.animation.fadeOut(tween(180)) }, contentAlignment = Alignment.BottomEnd, label = "fetched") { big ->
            if (big) FetchedCard(fetched, part, Modifier.swipeAway(Unit) { all.away = all.away + ids; card = false }, open)
            else FetchedRing(fetched, part, open)
        }
    }
}

/** Songs coming from the person's other devices, said a moment: how many are left and how far they have come. Pressed, Music's Downloaded. */
@Composable
fun FetchedCard(fetched: List<Download>, part: Float, modifier: Modifier, open: () -> Unit) {
    val type = LocalType.current; val shape = RoundedCornerShape(14.dp); val accent = Ink.pandan; val track = Ink.ivory.copy(alpha = .12f)
    val lead = fetched.firstOrNull { it.state == Saved2.Running } ?: fetched[0]
    Box(modifier.widthIn(max = 520.dp).fillMaxWidth().solidFloating(shape).pointerInput(Unit) { detectTapGestures { open() } }.drawBehind {
        val h = 3.dp.toPx(); drawRect(track, Offset(0f, size.height - h), Size(size.width, h)); drawRect(accent, Offset(0f, size.height - h), Size(size.width * part, h))
    }) {
        Row(Modifier.fillMaxWidth().padding(start = 10.dp, end = 14.dp, top = 8.dp, bottom = 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Art(lead.song?.title ?: lead.title.name, lead.song?.art ?: lead.art, 32.dp, radius = 7.dp)
            Column(Modifier.weight(1f)) {
                Txt(tr("Getting songs from your other devices"), type.label, maxLines = 2)
                Txt(listOf(counted(fetched.size, "song"), "${(part * 100).toInt()}%").joinToString("  ·  "), type.small, maxLines = 1)
            }
            Txt(tr("Open"), type.label.copy(color = accent), maxLines = 1)
        }
    }
}

/** [FetchedCard] once it has said so: a small ring beside the tabs, filling as the songs come. */
@Composable
fun FetchedRing(fetched: List<Download>, part: Float, open: () -> Unit) {
    val running = fetched.any { it.state == Saved2.Running }
    Box(Modifier.size(44.dp).solidFloating(CircleShape).pointerInput(Unit) { detectTapGestures { open() } }
        .semantics { contentDescription = tr("Getting songs from your other devices") }, Alignment.Center) {
        Box(Modifier.size(32.dp).downloadRing(if (running) Saved2.Running else Saved2.Waiting, part, 2.5.dp), Alignment.Center) { Icon(Icons.download, 13.dp, if (running) Ink.pandan else Ink.mute) }
    }
}

/** What floats over a page (the downloading bar, its card and ring): never see-through, as a frosted theme's cards are, edged and lifted off it. */
fun Modifier.solidFloating(shape: androidx.compose.ui.graphics.Shape): Modifier =
    shadow(10.dp, shape, clip = false).clip(shape).background(Ink.panel, shape).border(1.dp, Ink.line, shape)

/** [DownloadsPill] as it looks: [going], what runs and waits; [rate], how fast all of it comes, in bytes a second. */
@Composable
fun DownloadsBar(going: List<Download>, rate: Long, modifier: Modifier, open: () -> Unit, pause: () -> Unit) {
    val type = LocalType.current
    val running = going.filter { it.state == Saved2.Running }
    val lead = running.firstOrNull() ?: going[0]
    val part by animateFloatAsState((going.sumOf { it.part.toDouble() } / going.size).toFloat().coerceIn(0f, 1f), tween(450))
    // A time to go for all of them only where each says how large it is.
    val left = if (rate > 0 && going.all { it.total > 0 }) going.sumOf { (it.total - it.bytes).coerceAtLeast(0) } * 1000 / rate else -1
    val shape = RoundedCornerShape(14.dp); val accent = Ink.pandan; val track = Ink.ivory.copy(alpha = .12f)
    Box(modifier.widthIn(max = 520.dp).fillMaxWidth().solidFloating(shape).pointerInput(Unit) { detectTapGestures { open() } }.drawBehind {
        val h = 3.dp.toPx(); drawRect(track, Offset(0f, size.height - h), Size(size.width, h)); drawRect(accent, Offset(0f, size.height - h), Size(size.width * part, h))
    }) {
        Row(Modifier.fillMaxWidth().padding(start = 10.dp, end = 4.dp, top = 8.dp, bottom = 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Box(Modifier.size(30.dp).downloadRing(lead.state, part, 2.5.dp), Alignment.Center) { Icon(Icons.download, 13.dp, if (running.isEmpty()) Ink.mute else accent) }
            Column(Modifier.weight(1f)) {
                val name = lead.song?.title ?: if (lead.film) lead.title.name else (lead.title.name + "  " + (place(lead.season, lead.number) ?: lead.name.orEmpty())).trim()
                Txt(if (going.size == 1) tr("Downloading {1}", name) else tr("{1} downloads", going.size), type.label, maxLines = 1)
                Txt(listOfNotNull("${(part * 100).toInt()}%", if (rate > 0) paceOf(rate) else if (running.isEmpty()) lead.why ?: tr("Waiting") else null, leftText(left)).joinToString("  ·  "), type.small, maxLines = 1)
            }
            Box(Modifier.pointerInput(Unit) { detectTapGestures { pause() } }.size(40.dp), Alignment.Center) { Icon(Icons.pause, 16.dp, Ink.ivory) }
        }
    }
}

/** How far a download has come: a bar the width of its row, the accent while it runs, quiet while it waits or is paused, chili where it stopped. */
@Composable
fun DownloadBar(d: Download, modifier: Modifier = Modifier) {
    val part by animateFloatAsState(d.part.coerceIn(0f, 1f), tween(450))
    val fill = when (d.state) { Saved2.Running -> Ink.pandan; Saved2.Failed -> Ink.chili; else -> Ink.mute }; val track = Ink.ivory.copy(alpha = .12f)
    Box(modifier.fillMaxWidth().height(5.dp).drawBehind {
        val r = CornerRadius(size.height / 2)
        drawRoundRect(track, cornerRadius = r)
        if (part > 0f) drawRoundRect(fill, size = Size((size.width * part).coerceAtLeast(size.height), size.height), cornerRadius = r)
    })
}

/** A download's progress drawn round what it is on (a round button, an episode's mark): the accent while it runs, quiet while it waits or is paused. Nothing once it is there. */
fun Modifier.downloadRing(state: Saved2?, part: Float, width: Dp = 3.dp): Modifier = if (state == null || state == Saved2.Done || state == Saved2.Failed) this else drawBehind {
    val w = width.toPx(); val tl = Offset(w / 2, w / 2); val sz = Size(size.width - w, size.height - w)
    drawArc(Ink.ivory.copy(alpha = .14f), 0f, 360f, false, tl, sz, style = Stroke(w))
    if (part > 0f) drawArc(if (state == Saved2.Running) Ink.pandan else Ink.mute, -90f, 360f * part.coerceIn(0f, 1f), false, tl, sz, style = Stroke(w, cap = StrokeCap.Round))
}

/** Downloads: the Library's ([under]) on a wide screen, or alone; and a phone's. */
@Composable
fun DownloadsScreen(nav: Nav, under: Boolean = false) {
    if (LocalWide.current) DownloadsWide(nav, under) else DownloadsPhone(nav)
}

/** Room beside a row of chips for the ring one in focus has around it (a TV's, thick, the widest), which a scrolled row would cut off at its ends. */
private val RING = 10.dp
/** Laid out [by] wider on each side than its place and drawn past its edges: what is in it stays in line with what is above it. */
private fun Modifier.bleed(by: Dp) = layout { m, c ->
    val px = by.roundToPx()
    val p = m.measure(if (c.hasBoundedWidth) c.copy(minWidth = c.minWidth + 2 * px, maxWidth = c.maxWidth + 2 * px) else c)
    layout(p.width - 2 * px, p.height - 2 * px) { p.place(-px, -px) }
}

/** The kinds Downloads sorts by: a person's broad ones, and Music (songs kept, each album or artist a folder, YouTube's one). */
internal val downloadKinds = kinds + ("Audiobooks" to setOf("AudioBook")) + ("Music" to setOf(MUSIC))

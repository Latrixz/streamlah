package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/*
 * Downloads › On device (design boards device-videos-*): the videos already here, as a plain video player shows them. Their folders, those left
 * partway first; a folder's videos with a frame of each; and what to say where there is nothing.
 */

/** Whether Downloads has its two halves here. */
internal val Store.hasDeviceVideos get() = deviceVideos.files != null
/** On device is the half that is open. */
internal val Store.deviceOpen get() = hasDeviceVideos && deviceVideos.kept.open

/** Downloaded | On device. */
@Composable
internal fun DeviceSwitch(modifier: Modifier = Modifier, fill: Boolean = false) {
    val v = LocalStore.current.deviceVideos
    SlidingChoice(listOf(tr("Downloaded"), tr("On device")), if (v.kept.open) 1 else 0, modifier, if (fill) 44.dp else 40.dp, fill = fill) { v.open(it == 1) }
}

/** Looked for as the page comes up, and again while it is there where the system says it at once. */
@Composable
private fun KeepsLooking() {
    val v = LocalStore.current.deviceVideos
    LaunchedEffect(Unit) { v.refresh(); while (true) { delay(if (v.asks) 1_500 else 20_000); if (v.asks) { if (v.allowedNow()) v.refresh() } else if (v.files?.all == true) v.refresh() } }
}

/** The half of Downloads that is this device's own videos, [edge] from the sides; [entry] on what the focus comes to first. */
@Composable
internal fun DevicePart(nav: Nav, edge: Dp, entry: Modifier) {
    val store = LocalStore.current; val v = store.deviceVideos; val f = v.files ?: return
    KeepsLooking()
    val list = v.list
    when {
        v.asks -> Column(Modifier.fillMaxSize().scrollsDown().padding(bottom = 120.dp)) {
            if (v.kept.refused) DeviceEmpty(Icons.lock, tr("Streamlah can't see your videos"), tr("Allow videos in this device's settings. Their names and pictures stay on this device.")) {
                Ivory(tr("Open settings"), Icons.settings, entry) { if (!f.openSettings()) v.allow() }
                OpenOne(nav)
            } else FirstTime(nav, tr("Show my videos"), entry) { v.allow() }
        }
        list == null -> Box(Modifier.fillMaxWidth().padding(top = 80.dp), Alignment.Center) { Busy() }
        !f.all && list.folders.isEmpty() -> Column(Modifier.fillMaxSize().scrollsDown().padding(bottom = 120.dp)) { FirstTime(nav, tr("Add a folder"), entry) { v.addFolder() } }
        list.videos.isEmpty() && list.folders.none { it.own } -> Column(Modifier.fillMaxSize().scrollsDown().padding(bottom = 120.dp)) {
            if (store.platform.isTv) DeviceEmpty(Icons.tv, tr("No videos on this TV yet"), tr("Plug in a USB drive with videos and it shows here.")) {
                Ivory(tr("Look again"), Icons.refresh, entry) { again(store) }
                Button(tr("Play a link")) { nav.push(Screen.PlayLink) }
            } else DeviceEmpty(Icons.folder, tr("No videos on this device yet"), tr("Videos you record, or copy to this device, show here by themselves.")) {
                if (f.adds) Ivory(tr("Add a folder"), Icons.plus, entry) { v.addFolder() } else Ivory(tr("Open a file"), Icons.folder, entry) { openFile(store, nav) }
                Button(tr("Look again")) { again(store) }
            }
        }
        v.folders().isEmpty() -> Column(Modifier.fillMaxSize().scrollsDown().padding(bottom = 120.dp)) {
            DeviceEmpty(Icons.viewOff, tr("All your folders are hidden"), tr("They are still here, but you chose not to show them.")) { Ivory(tr("Choose what to show"), null, entry) { hiddenSheet(store, nav) } }
        }
        else -> DeviceShelves(nav, edge, entry)
    }
}

private fun again(store: Store) { val v = store.deviceVideos; store.scope.launch { v.refresh(); if (v.videos().isEmpty()) store.notice = tr("No videos were found") } }
private fun openFile(store: Store, nav: Nav) { if (!store.platform.pickVideo { name, url -> nav.push(playDirect(store, url, name)) }) store.notice = tr("This device can't choose files") }
@Composable private fun OpenOne(nav: Nav) { val store = LocalStore.current; Button(tr("Open a file")) { openFile(store, nav) } }

@Composable
private fun FirstTime(nav: Nav, button: String, entry: Modifier, go: () -> Unit) =
    DeviceEmpty(Icons.film, tr("Your own videos, here"), tr("Play what is already on this device, with your place kept, subtitles and picture settings. Their names and pictures stay on this device: nothing is sent or synced.")) {
        Ivory(button, null, entry, onClick = go)
        OpenOne(nav)
    }

/** The folders, or all videos at once; what was left partway first. */
@Composable
private fun DeviceShelves(nav: Nav, edge: Dp, entry: Modifier) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current; val v = store.deviceVideos
    var all by rememberSaveable { mutableStateOf(false) }
    val going = remember(v.list, v.kept) { v.going().take(20) }
    val folders = remember(v.list, v.kept) { v.folders() }
    val videos = remember(v.list, v.kept, all) { if (all) v.sorted(v.videos()) else emptyList() }
    val back = rememberBack(nav)
    val firstKey = going.firstOrNull()?.let { "going " + it.id } ?: if (all) videos.firstOrNull()?.id else folders.firstOrNull()?.id
    fun Modifier.mark(key: String) = then(back.on(key)).then(if (key == firstKey) entry else Modifier)
    DeviceGrid(edge, all && !wide) {
        // One line of the grid: the row coming in, once something is left partway, moves what is under it down, not itself out of sight.
        whole(" top") { Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
            if (going.isNotEmpty()) Column(Modifier.fillMaxWidth().padding(bottom = 4.dp), Arrangement.spacedBy(10.dp)) {
                Txt(tr("Keep watching"), type.row)
                Margins(edge, edge) { val drag = rememberLazyListState(); LazyRow(Modifier.mouseDrags(drag).focusGroup(), drag, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(going, key = { it.id }) { x -> VideoTile(x, Modifier.width(210.dp).mark("going " + x.id), onLong = { back.at = "going " + x.id; videoSheet(store, nav, x) }) { back.at = "going " + x.id; nav.push(v.play(x)) } }
                } }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                // Long words (Tamil's) on a phone slide along; the order keeps its room.
                Row(Modifier.weight(1f).then(if (wide) Modifier else Modifier.horizontalScroll(rememberScrollState())), Arrangement.spacedBy(20.dp), Alignment.CenterVertically) {
                    ShelfWord(tr("Folders"), !all) { all = false }
                    ShelfWord(tr("All videos"), all) { all = true }
                }
                SortWord(nav)
            }
        } }
        if (all) videosOf(videos, nav, store, wide, back, videos) { mark(it) }
        else items(folders, key = { it.id }) { f -> FolderTile(f, Modifier.mark(f.id), onLong = { back.at = f.id; folderSheet(store, nav, f) }) { back.at = f.id; nav.push(Screen.DeviceFolder(f.id, f.name)) } }
    }
}

/** What the focus comes back to, with a remote or keys, once a menu closed or what was opened is left. */
private class Back(private val saved: MutableState<String?>, private val away: MutableState<Boolean>) {
    val focus = FocusRequester()
    var at: String? get() = saved.value; set(v) { saved.value = v; away.value = true }
    /** Something was opened from here since this was last asked. */
    fun returned() = away.value.also { away.value = false }
    /** Asked twice: from outside, the page's frame takes the first asking to the first thing on it (focusRestorer in App), and only then to this. */
    suspend fun take(first: FocusRequester) { if (focus.take()) focus.take() else first.take() }
    fun on(key: String): Modifier = if (at == key) Modifier.focusRequester(focus) else Modifier
}
@Composable
private fun rememberBack(nav: Nav, /** Where that is gone. */ first: FocusRequester = nav.entry): Back {
    val at = rememberSaveable { mutableStateOf<String?>(null) }; val away = rememberSaveable { mutableStateOf(false) }; val b = remember { Back(at, away) }
    if (LocalStore.current.platform.keys) {
        var seen by remember { mutableIntStateOf(nav.closedSheet) }
        LaunchedEffect(nav.closedSheet) { if (nav.closedSheet != seen) { seen = nav.closedSheet; b.returned(); delay(60); b.take(first) } }
        // The page of the tab itself, back from a folder, search or a video.
        if (first === nav.entry) LaunchedEffect(nav.stack.isEmpty()) { if (nav.stack.isEmpty() && b.returned()) b.take(first) }
    }
    return b
}

private fun LazyGridScope.whole(key: String, f: @Composable () -> Unit) = item(key = key, span = { GridItemSpan(maxLineSpan) }) { f() }
@Composable
private fun DeviceGrid(edge: Dp, /** Lines, not tiles: a phone's videos. */ lines: Boolean, content: LazyGridScope.() -> Unit) {
    val wide = LocalWide.current
    Margins(60.dp, 110.dp) { val barred = rememberLazyGridState(); LazyVerticalGrid(if (wide) GridCells.Adaptive(190.dp) else if (lines) GridCells.Adaptive(320.dp) else GridCells.Adaptive(150.dp), Modifier.fillMaxSize().focusGroup().scrollBar(barred), barred,
        contentPadding = PaddingValues(edge, 6.dp, edge, 120.dp), horizontalArrangement = Arrangement.spacedBy(if (wide) 16.dp else 12.dp), verticalArrangement = Arrangement.spacedBy(if (lines) 6.dp else 18.dp), content = content) }
}
private fun LazyGridScope.videosOf(l: List<DeviceVideo>, nav: Nav, store: Store, wide: Boolean, back: Back, among: List<DeviceVideo>, mark: Modifier.(String) -> Modifier) =
    items(l, key = { it.id }) { x ->
        fun held() { back.at = x.id; videoSheet(store, nav, x) }
        fun play() { back.at = x.id; nav.push(store.deviceVideos.play(x, among)) }
        if (wide) VideoTile(x, Modifier.mark(x.id), ::held, ::play) else VideoLine(x, Modifier.mark(x.id), ::held, ::play)
    }

@Composable
private fun SortWord(nav: Nav) {
    val store = LocalStore.current; val v = store.deviceVideos; val type = LocalType.current
    Row(Modifier.pressable(12.dp) { sortSheet(store, nav) }.padding(horizontal = 8.dp, vertical = 8.dp), Arrangement.spacedBy(5.dp), Alignment.CenterVertically) { Txt(v.kept.sort.label, type.small.copy(fontSize = 13.sp), maxLines = 1); Icon(Icons.down, 12.dp, Ink.mute) }
}
private fun sortSheet(store: Store, nav: Nav) {
    val v = store.deviceVideos
    nav.sheet = Sheet(tr("Sort"), null, DeviceSort.entries.map { s -> s.label to { v.sort(s) } }, chosen = v.kept.sort.ordinal)
}
private fun hiddenSheet(store: Store, nav: Nav) {
    val v = store.deviceVideos
    nav.sheet = Sheet(tr("Hidden folders"), tr("Choose one to show it again"), v.kept.hidden.sortedBy { v.folderName(it).lowercase() }.map { dir -> v.folderName(dir) to { v.show(dir) } })
}

/** On device's ···: folders, what plays by itself, what is hidden. */
internal fun deviceMenu(store: Store, nav: Nav) {
    val v = store.deviceVideos; val f = v.files ?: return
    nav.sheet = menuOf(tr("On device"), v.list?.let { counted(v.videos().size, "video") + "  ·  " + sizeText(v.videos().sumOf { x -> x.size }) }, listOf(
        if (f.adds) Doing(tr("Add a folder"), Icons.plus) { v.addFolder() } else null,
        Doing(tr("Open a file"), Icons.folder) { openFile(store, nav) },
        Doing(tr("Play a link"), Icons.link) { nav.push(Screen.PlayLink) },
        Doing(tr("Sort"), Icons.oldest, 2, value = v.kept.sort.label) { sortSheet(store, nav) },
        Doing(tr("Look again"), Icons.refresh, 2) { again(store) },
        if (v.kept.hidden.isEmpty()) null else Doing(tr("Hidden folders"), Icons.viewOff, 2, value = v.kept.hidden.size.toString()) { hiddenSheet(store, nav) },
    ), art = signArt(Icons.film))
}

private fun folderSheet(store: Store, nav: Nav, f: VideoFolder) {
    val v = store.deviceVideos; val l = v.inside(f.id)
    nav.sheet = menuOf(f.name, counted(l.size, "video") + "  ·  " + sizeText(l.sumOf { it.size }), listOf(
        Doing(tr("Open"), Icons.folder) { nav.push(Screen.DeviceFolder(f.id, f.name)) },
        Doing(tr("Hide this folder"), Icons.viewOff) { v.hide(f.id) },
        // Only from this list: its files stay.
        if (f.own) Doing(tr("Remove from this list"), Icons.bin, danger = true) { v.forget(f.id) } else null,
    ), main = true) { l.maxByOrNull { it.at }?.let { VideoPicture(it, Modifier.size(MENU_WIDE.first, MENU_WIDE.second).clip(RoundedCornerShape(12.dp))) } ?: signArt(Icons.folder)() }
}

/** All that can be done with a video, held. */
internal fun videoSheet(store: Store, nav: Nav, x: DeviceVideo) {
    val v = store.deviceVideos; val part = v.part(x); val named = v.title(x); val left = if (part > 0f && part < 1f) leftText(v.leftMs(x)) else null
    nav.sheet = menuOf(v.shown(x), listOfNotNull(x.name.takeIf { named != null }, sizeText(x.size), v.length(x).takeIf { it > 0 }?.let(::clock)).joinToString("  ·  "), listOf(
        Doing(if (left != null) tr("Play") + "  ·  " + left else tr("Play"), Icons.play) { nav.push(v.play(x)) },
        if (part > 0f && part < 1f) Doing(tr("Play from the start"), Icons.refresh) { nav.push(v.play(x, start = true)) } else null,
        if (part == 1f) Doing(tr("Mark as not watched"), Icons.check) { v.setWatched(x, false) } else Doing(tr("Mark as watched"), Icons.check) { v.setWatched(x, true) },
        Doing(tr("Which title is it?"), Icons.search, 2) { nav.push(Screen.WhichTitle(directTitle(x.url, tidyName(x.name.substringBeforeLast('.')))) { t -> v.name(x, t) }) },
        if (named != null) Doing(tr("Use the file's name"), Icons.edit, 2) { v.name(x, null) } else null,
        if (store.platform.showsWhere(x.path)) Doing(tr("Show in folder"), Icons.folder, 2) { store.platform.showWhere(x.path) } else null,
        Doing(tr("Hide this folder"), Icons.viewOff, 2) { v.hide(x.dir) },
        Doing(tr("Delete from device"), Icons.bin, danger = true) { deleteSheet(store, nav, x) },
    ), main = true, over = v.folderName(x.dir)) {
        if (named?.poster != null) posterArt(named)() else VideoPicture(x, Modifier.size(MENU_WIDE.first, MENU_WIDE.second).clip(RoundedCornerShape(12.dp)))
    }
}
/** Always asked first; what keeps it is the first answer. */
internal fun deleteSheet(store: Store, nav: Nav, x: DeviceVideo) {
    val v = store.deviceVideos
    nav.sheet = Sheet(tr("Delete {1}?", x.name), if (v.files?.bins == true) tr("The file goes to this computer's bin.") else tr("The file is deleted from this device, not only from Streamlah. This can't be undone."),
        listOf(tr("Keep it") to {}, tr("Delete") to { v.delete(x) }))
}

/** A frame of it, made as it is first seen; until then, and where none can be, its sign. */
@Composable
internal fun VideoPicture(x: DeviceVideo, modifier: Modifier) {
    val store = LocalStore.current; val v = store.deviceVideos; val context = LocalPlatformContext.current
    val path = remember(x) { v.picture(x) }; val made = v.pictureMade(x)
    val there by produceState(false, path, made) { value = path != null && withContext(Dispatchers.Default) { store.platform.fileThere(path) } }
    LaunchedEffect(x) { delay(200); v.peek(x) }
    Box(modifier.background(blankGround), Alignment.Center) {
        if (there && path != null) AsyncImage(remember(path, made) { ImageRequest.Builder(context).data("file://$path").memoryCacheKey("$path#$made").build() }, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Icon(Icons.film, 24.dp, Ink.mute)
    }
}
/** Its picture with its length on it and how far along its foot; the poster too, where the person said which title it is. */
@Composable
private fun PictureOf(x: DeviceVideo, modifier: Modifier) {
    val v = LocalStore.current.deviceVideos; val part = v.part(x); val long = v.length(x)
    Box(modifier.aspectRatio(16f / 9).clip(RoundedCornerShape(12.dp))) {
        VideoPicture(x, Modifier.fillMaxSize())
        v.title(x)?.takeIf { it.poster != null }?.let { t -> BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .45f)).padding(7.dp)) { Poster(t, (maxHeight * 2) / 3, maxHeight, radius = 6.dp) } }
        if (long > 0) Txt(clock(long), LocalType.current.small.copy(color = Color.White, fontSize = 11.sp), Modifier.align(Alignment.BottomEnd).padding(end = 6.dp, bottom = if (part > 0f && part < 1f) 13.dp else 6.dp).background(Color.Black.copy(alpha = .68f), RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 1.dp), 1)
        if (part > 0f && part < 1f) Box(Modifier.align(Alignment.BottomStart).padding(6.dp).fillMaxWidth().height(3.dp).farLine(part))
    }
}
/** Its line of small words; from the right, each kept whole ("700 MB" isn't parted by the Arabic beside it). */
private fun under(store: Store, x: DeviceVideo): String { val v = store.deviceVideos; val p = v.part(x)
    return listOfNotNull(if (p > 0f && p < 1f) leftText(v.leftMs(x)) else if (p == 1f) tr("Watched") else null, sizeText(x.size), x.at.takeIf { it > 0 }?.let { dayText(dayNow(it).toInt()) }).joinToString("  ·  ") { if (Lang.code == "ar") "\u2068$it\u2069" else it } }

/** Words under a picture, in from the ring a remote's or the keys' focus draws round both; [last]: over its foot too. */
@Composable
private fun Modifier.clearOfRing(last: Boolean = false) = if (LocalStore.current.platform.keys) padding(start = 8.dp, end = 8.dp, bottom = if (last) 7.dp else 0.dp) else this

@Composable
private fun VideoTile(x: DeviceVideo, modifier: Modifier, onLong: () -> Unit, onClick: () -> Unit) {
    val store = LocalStore.current; val type = LocalType.current; val lift = rememberCardLift()
    Column(modifier.pressable(12.dp, picture = lift, onLong = onLong, onClick = onClick), Arrangement.spacedBy(3.dp)) {
        PictureOf(x, Modifier.fillMaxWidth().lifted(lift, 12.dp))
        Txt(store.deviceVideos.shown(x), type.label, Modifier.padding(top = 4.dp).clearOfRing(), 2)
        Txt(under(store, x), type.small, Modifier.clearOfRing(true), 1)
    }
}
/** A phone's: a line, its picture at the start. */
@Composable
private fun VideoLine(x: DeviceVideo, modifier: Modifier, onLong: () -> Unit, onClick: () -> Unit) {
    val store = LocalStore.current; val type = LocalType.current
    Row(modifier.fillMaxWidth().pressable(14.dp, onLong = onLong, onClick = onClick).padding(vertical = 5.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        PictureOf(x, Modifier.width(132.dp))
        Column(Modifier.weight(1f)) { Txt(store.deviceVideos.shown(x), type.label, maxLines = 2); Txt(under(store, x), type.small, Modifier.padding(top = 2.dp), 2) }
    }
}
/** A folder: the newest picture in it, over two more that say there are others. */
@Composable
private fun FolderTile(f: VideoFolder, modifier: Modifier, onLong: () -> Unit, onClick: () -> Unit) {
    val store = LocalStore.current; val type = LocalType.current; val v = store.deviceVideos
    val l = remember(f.id, v.list, v.kept.hidden) { v.inside(f.id) }; val last = l.maxByOrNull { it.at }
    Column(modifier.pressable(14.dp, onLong = onLong, onClick = onClick), Arrangement.spacedBy(3.dp)) {
        Box(Modifier.fillMaxWidth(), Alignment.TopCenter) {
            Box(Modifier.fillMaxWidth(.68f).height(20.dp).background(Ink.line.copy(alpha = .6f), RoundedCornerShape(12.dp)))
            Box(Modifier.padding(top = 5.dp).fillMaxWidth(.84f).height(20.dp).background(Ink.line, RoundedCornerShape(12.dp)))
            Box(Modifier.padding(top = 10.dp).fillMaxWidth().aspectRatio(16f / 9).clip(RoundedCornerShape(12.dp)).background(blankGround), Alignment.Center) { if (last != null) VideoPicture(last, Modifier.fillMaxSize()) else Icon(Icons.folder, 26.dp, Ink.mute) }
        }
        Txt(f.name, type.label, Modifier.padding(top = 4.dp).clearOfRing(), 1)
        Txt(if (f.there) counted(l.size, "video") else tr("Not here now"), type.small, Modifier.clearOfRing(true), 1)
    }
}

/** A folder opened: the folders in it, then its videos. */
@Composable
fun DeviceFolderPage(s: Screen.DeviceFolder, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current; val v = store.deviceVideos; val edge = if (wide) 56.dp else 20.dp
    KeepsLooking()
    // A private space opened over it: what is here is the profile's own.
    val f = v.files; LaunchedEffect(f == null) { if (f == null) nav.stack.remove(s) }; if (f == null) return
    val folders = remember(v.list, v.kept) { v.foldersIn(s.dir) }; val videos = remember(v.list, v.kept) { v.videosIn(s.dir) }
    val first = remember { FocusRequester() }; val back = rememberBack(nav, first)
    val loaded = v.list != null; val firstKey = folders.firstOrNull()?.id ?: videos.firstOrNull()?.id
    if (store.platform.keys) LaunchedEffect(loaded) { if (loaded && (back.at == null || !back.focus.take())) first.take() }
    fun Modifier.mark(key: String) = then(back.on(key)).then(if (key == firstKey) Modifier.focusRequester(first) else Modifier)
    Column(Modifier.fillMaxSize().ground().clearOfTop().padding(top = if (wide) 28.dp else 18.dp)) {
        Row(Modifier.padding(start = edge, end = edge - 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            PageName(s.name, nav, Modifier.weight(1f))
            PlayerKey(Icons.search, tr("Search"), 44, Ink.ivory) { nav.push(Screen.DeviceFind) }
        }
        val gone = loaded && folders.isEmpty() && videos.isEmpty(); val away = v.list?.folders?.firstOrNull { it.id == s.dir }?.there != true
        if (!gone && loaded) Row(Modifier.padding(start = edge, end = edge - 8.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            val l = remember(v.list, v.kept) { v.inside(s.dir) }
            Txt(counted(l.size, "video") + "  ·  " + sizeText(l.sumOf { it.size }), type.small.copy(fontSize = 13.sp), Modifier.weight(1f), 1); SortWord(nav)
        }
        if (!loaded) Box(Modifier.fillMaxWidth().padding(top = 80.dp), Alignment.Center) { Busy() }
        else if (gone) Column(Modifier.fillMaxSize().scrollsDown().padding(bottom = 120.dp)) {
            if (away) DeviceEmpty(Icons.folder, tr("This folder isn't here now"), if (f.adds) tr("Plug its drive in again, or choose where the folder is now.") else tr("Plug its drive in again.")) {
                Ivory(tr("Look again"), Icons.refresh, Modifier.focusRequester(first)) { again(store) }
                if (f.adds) Button(tr("Find the folder")) { v.addFolder(s.dir); nav.pop() }
                if (!f.all) Button(tr("Remove from this list")) { v.forget(s.dir); nav.pop() }
            } else DeviceEmpty(Icons.folder, tr("No videos in this folder"), tr("Videos you record, or copy to this device, show here by themselves.")) { Ivory(tr("Look again"), Icons.refresh, Modifier.focusRequester(first)) { again(store) } }
        }
        else DeviceGrid(edge, !wide && folders.isEmpty()) {
            items(folders, key = { it.id }) { x -> FolderTile(x, Modifier.mark(x.id), onLong = { back.at = x.id; folderSheet(store, nav, x) }) { back.at = x.id; nav.push(Screen.DeviceFolder(x.id, x.name)) } }
            // Lines under tiles of folders take the page's whole width.
            if (!wide && folders.isNotEmpty()) for (x in videos) whole(x.id) { VideoLine(x, Modifier.mark(x.id), { back.at = x.id; videoSheet(store, nav, x) }) { back.at = x.id; nav.push(v.play(x, videos)) } }
            else videosOf(videos, nav, store, wide, back, videos) { mark(it) }
        }
    }
}

/** Searched through by the names of files and folders. */
@Composable
fun DeviceFindPage(nav: Nav) {
    val store = LocalStore.current; val wide = LocalWide.current; val v = store.deviceVideos; val edge = if (wide) 56.dp else 20.dp
    KeepsLooking()
    val files = v.files; LaunchedEffect(files == null) { if (files == null) nav.stack.remove(Screen.DeviceFind) }; if (files == null) return
    val kept = rememberSaveable { mutableStateOf("") }; val words = rememberTextFieldState(kept.value); val box = remember { FocusRequester() }; val back = rememberBack(nav, box)
    LaunchedEffect(Unit) { if (back.at == null || !back.focus.take()) box.take() }
    val typed = words.text.toString(); SideEffect { kept.value = typed }
    val found = remember(typed, v.list, v.kept) { v.find(typed) }
    Column(Modifier.fillMaxSize().ground().clearOfTop().padding(top = 18.dp)) {
        Row(Modifier.padding(horizontal = edge).padding(bottom = 10.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) { BackKey(nav); Field(words, tr("Search your videos"), Modifier.weight(1f).focusRequester(box)) {} }
        if (typed.isNotBlank() && found.isEmpty()) Column(Modifier.fillMaxSize().scrollsDown().padding(bottom = 120.dp)) {
            DeviceEmpty(Icons.search, tr("No video by that name"), tr("It looks through the names of files and folders. A camera's videos are often named by their date, such as 20261224.")) {}
        } else DeviceGrid(edge, !wide) { videosOf(found, nav, store, wide, back, found) { this.then(back.on(it)) } }
    }
}

/** Nothing to show: why, over wide cards fanned out, and its [buttons]; beside each other where there is room. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DeviceEmpty(icon: ImageVector, name: String, about: String, buttons: @Composable FlowRowScope.() -> Unit) {
    val type = LocalType.current; val wide = LocalWide.current
    val fan: @Composable () -> Unit = {
        Box(Modifier.size(290.dp, 150.dp), Alignment.Center) {
            for (i in 0..1) Box(Modifier.offset(x = if (i == 0) (-54).dp else 54.dp, y = 8.dp).rotate(if (i == 0) -9f else 9f).size(168.dp, 95.dp).background(Ink.raised, RoundedCornerShape(14.dp)).border(1.dp, Ink.ivory.copy(alpha = .08f), RoundedCornerShape(14.dp)))
            Box(Modifier.size(176.dp, 100.dp).background(Ink.panel, RoundedCornerShape(16.dp)).background(Ink.ivory.copy(alpha = .05f), RoundedCornerShape(16.dp)).border(1.dp, Ink.ivory.copy(alpha = .14f), RoundedCornerShape(16.dp)), Alignment.Center) { Icon(icon, 34.dp, Ink.pandan) }
        }
    }
    val said: @Composable (Boolean) -> Unit = { middle ->
        Column(horizontalAlignment = if (middle) Alignment.CenterHorizontally else Alignment.Start) {
            val align = if (middle) TextAlign.Center else TextAlign.Start
            Txt(name, type.title.copy(fontSize = 23.sp, lineHeight = 27.sp, textAlign = align), maxLines = 3)
            Txt(about, type.body.copy(textAlign = align), Modifier.padding(top = 6.dp).widthIn(max = if (middle) 320.dp else 420.dp), 8)
            FlowRow(Modifier.padding(top = 18.dp).focusGroup(), Arrangement.spacedBy(10.dp, if (middle) Alignment.CenterHorizontally else Alignment.Start), Arrangement.spacedBy(10.dp), content = buttons)
        }
    }
    if (wide) Row(Modifier.fillMaxWidth().padding(horizontal = 40.dp, vertical = 48.dp), Arrangement.spacedBy(36.dp), Alignment.CenterVertically) { fan(); said(false) }
    else Column(Modifier.fillMaxWidth().padding(start = 28.dp, end = 28.dp, top = 18.dp), Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally) { fan(); said(true) }
}

package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/** What the shield stopped on a website: a pop-up, the page sending itself to another site, or a request to an ad server. */
enum class BlockKind { Popup, Jump, Request }
@Immutable data class Blocked(val kind: BlockKind, val host: String)

/** An address a player in a frame lives at: an embed's page on another site than [page]'s. */
fun isFrameAddress(u: String, page: String) = hostIn(u) != hostIn(page) && !adFrame(u) && Regex("(?i)/(e|embed|v|player|watch|stream)[/?]|\\.html?(\\?|$)|/embed-").containsMatchIn(u)

/** A video [video] as it is to be asked for: by the site of the frame that played it ([frames], the last of another site), else [page]'s; with the browser's [agent] and [cookies]. */
fun caughtFrom(video: String, frames: List<String>, page: String, agent: String?, cookies: Map<String, String>): Caught {
    val by = frames.lastOrNull { hostIn(it) != hostIn(video) } ?: page
    val origin = Regex("^https?://[^/?#]+", RegexOption.IGNORE_CASE).find(by)?.value
    val h = LinkedHashMap<String, String>()
    if (origin != null) { h["Referer"] = "$origin/"; h["Origin"] = origin }
    agent?.let { h["User-Agent"] = it }
    if (cookies.isNotEmpty()) h["Cookie"] = cookies.entries.joinToString("; ") { "${it.key}=${it.value}" }
    return Caught(video, h, qualityOfAddress(video), page)
}

/**
 * A website shown to the person ([SiteBrowser]): the platform's page, and what it saw on it. The platform tells it what the
 * page asks for ([asked]), where it went ([went]) and what its shield stopped ([stopped]); it keeps the videos it played.
 */
abstract class SiteView(start: String, popups: Boolean) {
    var at by mutableStateOf(start); protected set
    var title by mutableStateOf(""); protected set
    var loading by mutableStateOf(true); protected set
    val blocked = mutableStateListOf<Blocked>()
    /** Videos the page played, as it asked for them: the newest last. */
    val videos = mutableStateListOf<String>()
    var popups by mutableStateOf(popups)
    /** Closed by itself (its own window, on a computer that has no other way to show it). */
    var gone by mutableStateOf(false); protected set
    private val frames = ArrayList<String>()
    /** Its site: a jump to another is stopped unless the person pressed a link to it. */
    val site get() = siteOf(at)

    /** Each address the page asks for (on the window's thread): a video kept, a frame's page noted. */
    fun asked(u: String) {
        if (isVideoAddress(u)) { if (u !in videos) videos += u }
        else if (isFrameAddress(u, at)) frames += u
    }
    fun went(u: String, title: String? = null) { at = u; title?.let { this.title = it } }
    fun named(t: String) { title = t }
    fun loaded(done: Boolean) { loading = !done }
    fun stopped(kind: BlockKind, host: String) { blocked += Blocked(kind, host) }

    /** A video it played, as it is to be asked for. */
    suspend fun caught(video: String): Caught = caughtFrom(video, frames.toList(), at, runCatching { agent() }.getOrNull(), runCatching { cookies(video) }.getOrNull().orEmpty())

    /** Draws the page. On a remote, [toBar] is called when Up goes past its top, or Menu is pressed. */
    @Composable abstract fun Page(modifier: Modifier, toBar: () -> Unit)
    abstract fun focusPage()
    /** Back a page; false where it is at its first. */
    abstract fun back(): Boolean
    abstract fun reload()
    abstract fun go(url: String)
    /** Its video stops (StreamLah's player plays it now), and its page goes quiet until [resume]. */
    abstract fun pause()
    abstract fun resume()
    abstract fun close()
    abstract suspend fun eval(script: String): String?
    abstract suspend fun cookies(url: String): Map<String, String>
    abstract suspend fun agent(): String
    /** Moved by a remote's pointer here (a television's): the hints say how. */
    open val pointer: Boolean get() = false
    /** Lies above StreamLah's own drawing (a computer's window, an iPhone's): what is shown with it goes beside it, never over it. */
    open val above: Boolean get() = false
    /** Something of StreamLah's is over it (a sheet): where it lies above StreamLah's drawing, it is put out of sight meanwhile. */
    open fun covered(on: Boolean) {}
    /** The person let its pop-ups through, or blocked them again. */
    open fun allowPopups(on: Boolean) { popups = on }
}

/** The page's own name and picture, as it gives them for sharing; its episode, where its address or name says. */
private const val ABOUT = """(function(){ function m(k){ var e = document.querySelector('meta[property="'+k+'"], meta[name="'+k+'"]'); return e ? e.content : ''; }
  return JSON.stringify([m('og:title') || document.title || '', m('og:image') || '']); })()"""

/** A website opened (Extensions › Websites › Open the site): its page, the bar along its top, the shield, and a video it played offered to StreamLah's player. */
@Composable
fun SiteBrowser(s: Screen.Site, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current
    val site = store.websites.of(s.url)
    var view by remember(s) { mutableStateOf(s.view) }
    var tried by remember(s) { mutableStateOf(s.view != null) }
    LaunchedEffect(s) { if (s.view == null) { s.view = store.platform.siteView(s.url, site?.site?.popups == true); view = s.view }; tried = true }
    val v = view
    if (v == null) {
        Box(Modifier.fillMaxSize().ground(), Alignment.Center) { if (!tried) Busy() else Column(Modifier.padding(24.dp), Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally) {
            Txt(tr("Websites can't be opened on this device"), type.row, maxLines = 3)
            Button(tr("Back")) { nav.pop() }
        } }
        return
    }
    SitePage(s, nav, v, site)
}

@Composable
private fun SitePage(s: Screen.Site, nav: Nav, view: SiteView, site: MediaServer?) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(view.gone) { if (view.gone) nav.pop() }
    LaunchedEffect(nav.sheet != null) { view.covered(nav.sheet != null) }
    // Kept while what it plays is over it; closed once it is left.
    DisposableEffect(view) { view.resume(); onDispose { if (s in nav.stack) view.pause() else view.close() } }
    store.platform.BackHandler(true) { if (!view.back()) nav.pop() }
    val bar = remember { FocusRequester() }
    val tv = store.platform.isTv || store.platform.keys
    LaunchedEffect(view) { delay(300); view.focusPage() }

    // A video it played: offered once, the newest; Stay here puts it away until another comes.
    var put by remember { mutableStateOf<String?>(null) }
    val offered = view.videos.lastOrNull()?.takeIf { it != put }
    var about by remember { mutableStateOf<Pair<String, String?>?>(null) }
    LaunchedEffect(offered) {
        if (offered == null) return@LaunchedEffect
        about = runCatching { view.eval(ABOUT)?.let { t -> Json.parseToJsonElement(unquote(t)) as? kotlinx.serialization.json.JsonArray } }.getOrNull()?.let { a ->
            val n = (a.getOrNull(0) as? JsonPrimitive)?.contentOrNull.orEmpty()
            SiteReader.cleanName(n.ifBlank { view.title.ifBlank { hostIn(view.at) ?: "" } }, view.at) to (a.getOrNull(1) as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
        } ?: (SiteReader.cleanName(view.title.ifBlank { hostIn(view.at) ?: "" }, view.at) to null)
    }
    fun play(video: String) = scope.launch {
        val c = view.caught(video)
        val (name, poster) = about ?: (hostIn(view.at).orEmpty() to null)
        val number = Regex("(?i)(?:episode|ep)[\\s._/-]*(\\d{1,4})(?![0-9])").find(view.at.substringBefore('?') + " " + view.title)?.groupValues?.get(1)?.toIntOrNull()
        view.pause(); put = video
        val source = store.websites.of(view.at)?.takeIf { it.site?.works == true }?.sourceId?.takeIf { id -> store.sources.any { it.id == id } }
        if (source != null) {
            // One of a website that is a source: its title, as its pages are; played again with what was caught here.
            store.websites.remember(view.at, listOf(c))
            val t = Title(name, view.at, source, poster)
            nav.push(Screen.Play(t, listOf(Episode(number?.let { tr("Episode {1}", it) } ?: name, null, number, view.at, null, null, null)), 0, 0))
        } else {
            val t = directTitle(c.url, name).copy(poster = poster)
            nav.push(Screen.Play(t, listOf(Episode(number?.let { tr("Episode {1}", it) } ?: name, null, number, directData(c.url, null, c.headers), null, null, null)), 0, 0))
        }
    }

    // The latest pop-up stopped, said a moment at the top.
    val lastBlock = view.blocked.lastOrNull { it.kind != BlockKind.Request }
    var toast by remember { mutableStateOf<Blocked?>(null) }
    LaunchedEffect(view.blocked.size) { if (lastBlock != null && lastBlock != toast) { toast = lastBlock; delay(2600); toast = null } }
    // How to move on a television, a few seconds when it opens.
    var hint by remember { mutableStateOf(view.pointer) }
    LaunchedEffect(Unit) { delay(7000); hint = false }

    val barRow = @Composable { m: Modifier ->
        Row(m.fillMaxWidth().height(50.dp).background(Ink.base.copy(alpha = .92f), RoundedCornerShape(25.dp)).padding(horizontal = 6.dp).focusGroup()
            .onPreviewKeyEvent { e -> if (e.type == KeyEventType.KeyDown && e.key == Key.DirectionDown) { view.focusPage(); true } else false },
            Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            RoundKey(Icons.back, tr("Back"), Modifier.focusRequester(bar)) { if (!view.back()) nav.pop() }
            RoundKey(Icons.refresh, tr("Reload")) { view.reload() }
            Row(Modifier.weight(1f).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                val host = hostIn(view.at).orEmpty()
                Txt(host, type.label, maxLines = 1)
                if (wide) Txt(view.at.substringAfter(host, "").substringBefore('?').takeIf { it.length > 1 }?.let { " " + it.trimEnd('/') }.orEmpty(), type.small, Modifier.weight(1f, false), 1)
            }
            val n = view.blocked.size
            Row(Modifier.pressable(17.dp) { shieldSheet(store, nav, view, site) }.height(34.dp).background(shieldHue.copy(alpha = .14f), RoundedCornerShape(17.dp)).padding(horizontal = 12.dp)
                .semantics { contentDescription = tr("{1} ads blocked", n) }, Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                Icon(Icons.shield, 16.dp, shieldHue)
                Txt(if (wide) tr("{1} ads blocked", n) else n.toString(), type.small.copy(color = shieldHue, fontWeight = FontWeight.Bold))
            }
            RoundKey(Icons.home, tr("The site's home")) { view.go(Regex("^https?://[^/?#]+").find(view.at)?.value?.plus("/") ?: s.url) }
            if (!view.pointer && view.above) RoundKey(Icons.close, tr("Close")) { nav.pop() }
        }
    }
    val card = @Composable { m: Modifier -> offered?.let { v ->
        val first = remember(v) { FocusRequester() }
        if (tv) LaunchedEffect(v) { first.take() }
        Column(m.widthIn(max = 360.dp).background(Ink.panel, RoundedCornerShape(20.dp)).border(1.dp, Ink.line, RoundedCornerShape(20.dp)).padding(14.dp).focusGroup(), Arrangement.spacedBy(10.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(58.dp, 36.dp).background(Brush.linearGradient(listOf(Color(0xFF40205F), Color(0xFFD04A6A))), RoundedCornerShape(8.dp)), Alignment.Center) { Icon(Icons.play, 16.dp, Color.White) }
                Column(Modifier.weight(1f)) {
                    Txt(tr("Video found"), type.label)
                    Txt(about?.first ?: hostIn(view.at).orEmpty(), type.small, maxLines = 1)
                }
            }
            val q = qualityOfAddress(v)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (q > 0) Tag("${q}p", true)
                Tag(streamKindOf(v).let { if (it == "M3U8") "HLS" else if (it == "DASH") "DASH" else v.substringBefore('?').substringAfterLast('.').uppercase().take(4) }, false)
                if (view.videos.size > 1) Tag(counted(view.videos.size, "stream"), false)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(tr("Play in Streamlah"), Icons.play, Look.Primary, Modifier.weight(1f).focusRequester(first)) { play(v) }
                Button(tr("Stay here")) { put = v; view.focusPage() }
            }
        }
    } }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (view.above) Column(Modifier.fillMaxSize().padding(10.dp), Arrangement.spacedBy(10.dp)) {
            barRow(Modifier)
            Box(Modifier.weight(1f).fillMaxWidth()) { view.Page(Modifier.fillMaxSize()) { scope.launch { bar.take() } } }
            if (offered != null) Box(Modifier.fillMaxWidth(), Alignment.CenterEnd) { card(Modifier) }
        } else {
            view.Page(Modifier.fillMaxSize().padding(top = 68.dp)) { scope.launch { bar.take() } }
            barRow(Modifier.padding(horizontal = 14.dp, vertical = 9.dp))
            if (view.loading) Box(Modifier.fillMaxWidth().padding(top = 60.dp), Alignment.TopCenter) { Busy(width = 40.dp, blob = 18.dp) }
            card(Modifier.align(Alignment.BottomEnd).padding(18.dp))
        }
        toast?.let { b -> Box(Modifier.fillMaxWidth().padding(top = if (view.above) 70.dp else 76.dp), Alignment.TopCenter) {
            Txt(if (b.kind == BlockKind.Jump) tr("Stopped a jump to {1}", b.host) else tr("Blocked a pop-up to {1}", b.host), type.small.copy(color = Ink.ivory), Modifier.background(Ink.base.copy(alpha = .92f), RoundedCornerShape(16.dp)).padding(horizontal = 14.dp, vertical = 8.dp), 1)
        } }
        if (hint && offered == null) Box(Modifier.fillMaxSize().padding(bottom = 18.dp), Alignment.BottomCenter) {
            Txt(tr("Arrows move the pointer · OK presses · Menu: the bar · Back: back a page"), type.small.copy(color = Ink.ivory), Modifier.background(Ink.base.copy(alpha = .9f), RoundedCornerShape(16.dp)).padding(horizontal = 14.dp, vertical = 8.dp), 2)
        }
    }
}

/** Round as the bar's buttons are: a sign, its name said for those who can't see it. */
@Composable
private fun RoundKey(icon: androidx.compose.ui.graphics.vector.ImageVector, said: String, modifier: Modifier = Modifier, onClick: () -> Unit) =
    Box(modifier.pressable(19.dp, onClick = onClick).size(38.dp).background(Ink.raised, RoundedCornerShape(19.dp)).semantics { contentDescription = said }, Alignment.Center) { Icon(icon, 18.dp) }

@Composable
private fun Tag(text: String, lit: Boolean) {
    val type = LocalType.current
    Txt(text, type.small.copy(color = if (lit) Ink.pandan else Ink.mute, fontWeight = FontWeight.Bold), Modifier.background(if (lit) Ink.pandan.copy(alpha = .14f) else Ink.line, RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 3.dp))
}

/** What the shield stopped on it, by kind; its pop-ups let through (kept for the site), or blocked again. */
private fun shieldSheet(store: Store, nav: Nav, view: SiteView, site: MediaServer?) {
    val by = view.blocked.groupBy { it.kind }
    fun line(k: BlockKind, said: (Int) -> String) = by[k]?.let { l -> said(l.size) + ": " + l.map { it.host }.distinct().take(3).joinToString(listComma()) }
    val note = listOfNotNull(
        line(BlockKind.Popup) { n -> if (n == 1) tr("{1} pop-up", n) else tr("{1} pop-ups", n) },
        line(BlockKind.Jump) { n -> if (n == 1) tr("{1} jump to another site", n) else tr("{1} jumps to other sites", n) },
        line(BlockKind.Request) { n -> if (n == 1) tr("{1} ad request", n) else tr("{1} ad requests", n) },
    ).joinToString("\n").ifEmpty { tr("Nothing yet") }
    val on = view.popups
    nav.sheet = Sheet(tr("{1} ads blocked", view.blocked.size), tr("On {1}, since it was opened", hostIn(view.at).orEmpty()) + "\n\n" + note, listOf(
        (if (on) tr("Block this site's pop-ups again") else tr("Allow this site's pop-ups")) to {
            view.allowPopups(!on)
            site?.let { s -> store.scope.launch { store.websites.popups(s, !on) } }
        },
        tr("Close") to {},
    ))
}

private fun unquote(t: String): String = if (t.startsWith("\"")) runCatching { Json.parseToJsonElement(t).jsonPrimitive.content }.getOrDefault(t) else t

/** The shield's colour: green, as what was kept out. */
private val shieldHue get() = if (Ink.light) Color(0xFF1E8A5F) else Color(0xFF5FE3B5)

/** Said where a computer's website is in a window of its own (Windows'): here, as the languages are read from here. */
internal fun ownWindowSaid() = tr("Opened in a window of its own")

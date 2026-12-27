package com.streamlah

import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * The sites whose pages may not send themselves to another one: the websites added as sources, and a source's own site while it is
 * open, as streaming sites throw their visitors to ads. Any other goes where it likes, as in any browser, but to the ad blockers'
 * servers. Read by the platforms' pages as a page is about to go somewhere.
 */
object StrictSites {
    @kotlin.concurrent.Volatile var now: Set<String> = emptySet()
    /** The page at [page] is one of them. */
    fun on(page: String?): Boolean = now.isNotEmpty() && page != null && siteOf(page) in now
}

/** What the shield stopped on a website: a pop-up, the page sending itself to another site, or a request to an ad server. */
enum class BlockKind { Popup, Jump, Request }
/** [url]: all of its address, where the platform says: a jump stopped by mistake can be opened anyway. */
@Immutable data class Blocked(val kind: BlockKind, val host: String, val url: String? = null)

/** An address a player in a frame lives at: an embed's page on another site than [page]'s. */
fun isFrameAddress(u: String, page: String) = hostIn(u) != hostIn(page) && !adFrame(u) && Regex("(?i)/(e|embed|v|player|watch|stream)[/?]|\\.html?(\\?|$)|/embed-").containsMatchIn(u)

/**
 * A video [video] as it is to be asked for: by the site the page itself asked as, where the platform says ([referer], Android's);
 * else that of the frame that played it ([frames], the last of another site), else [page]'s; with the browser's [agent] and [cookies].
 */
fun caughtFrom(video: String, frames: List<String>, page: String, agent: String?, cookies: Map<String, String>, referer: String? = null): Caught {
    val by = referer?.takeIf { it.startsWith("http", true) } ?: frames.lastOrNull { hostIn(it) != hostIn(video) } ?: page
    val origin = Regex("^https?://[^/?#]+", RegexOption.IGNORE_CASE).find(by)?.value
    val h = LinkedHashMap<String, String>()
    if (origin != null) { h["Referer"] = if (by == referer) by else "$origin/"; h["Origin"] = origin }
    agent?.let { h["User-Agent"] = it }
    if (cookies.isNotEmpty()) h["Cookie"] = cookies.entries.joinToString("; ") { "${it.key}=${it.value}" }
    return Caught(video, h, qualityOfAddress(video), page)
}

/** What kind of file [u] is, for its tag (HLS, MKV); null where its address doesn't say ("/get?id=1"). */
fun fileTag(u: String): String? = when (streamKindOf(u)) {
    "M3U8" -> "HLS"; "DASH" -> "DASH"
    else -> u.substringBefore('#').substringBefore('?').trimEnd('/').substringAfter("://").substringAfter('/', "").substringAfterLast('/').substringAfterLast('.', "").takeIf { Regex("[A-Za-z0-9]{2,4}").matches(it) }?.uppercase()
}

/** Whether the file at [u] is a song's (true) or a video's (false), by its kind and name as its server says them; null where it is neither (a ZIP, a PDF, an ad's). */
fun songFile(u: String, mime: String?, name: String?): Boolean? {
    if (!u.startsWith("http", true) || AdShield.blocks(hostIn(u) ?: return null)) return null
    val m = mime.orEmpty().lowercase(); val n = name.orEmpty().lowercase()
    return when {
        m.startsWith("video/") || "mpegurl" in m || "dash+xml" in m || Regex("\\.(mp4|mkv|webm|m4v|mov|avi|ts|flv|wmv|m3u8|mpd)$").containsMatchIn(n) || isVideoAddress(u) -> false
        m.startsWith("audio/") || Regex("\\.(mp3|m4a|aac|flac|ogg|oga|opus|wav)$").containsMatchIn(n) || isAudioAddress(u) -> true
        else -> null
    }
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
    /** Videos the page played, as it asked for them, and its audio files (an MP3 it played or offered): the newest last. */
    val videos = mutableStateListOf<String>()
    /** Of those, the audio files whose address doesn't say so (a link to download one, its kind told by its server). */
    val sounds = HashSet<String>()
    /** Whether [u], one of [videos], is a song's file rather than a video. */
    fun isSong(u: String) = u in sounds || isAudioAddress(u)
    var popups by mutableStateOf(popups)
    /** Closed by itself (its own window, on a computer that has no other way to show it). */
    var gone by mutableStateOf(false); protected set
    private val frames = ArrayList<String>()
    /** By video: the page it was asked for from, where the platform says. */
    private val referers = HashMap<String, String>()
    /** Which of [videos] are whole, not a part of another. */
    val whole = WholeVideos()
    private val reading = HashSet<String>()

    /** The HLS lists among [videos] not read yet, read as the page asked for them. */
    suspend fun readLists(platform: Platform) = kotlinx.coroutines.coroutineScope {
        whole.unread(videos.toList()).filter { reading.add(it) }.forEach { u ->
            launch {
                val c = caught(u)
                val got = try { kotlinx.coroutines.withTimeoutOrNull(8_000) { platform.send(u, c.headers, null, "GET") } } catch (e: kotlinx.coroutines.CancellationException) { reading -= u; throw e } catch (_: Throwable) { null }
                if (got?.ok == true) whole.read(u, got.text, got.at?.takeIf { it.startsWith("http") } ?: u) else whole.failed(u)
            }
        }
    }
    /** What is played for [video], once the lists asked for are read (a few seconds at most). */
    suspend fun wholeOf(video: String): String {
        kotlinx.coroutines.withTimeoutOrNull(4_000) { while (whole.unread(videos.toList()).isNotEmpty()) delay(80) }
        return whole.of(video, videos.filter { !isSong(it) })
    }
    /** Its site: a jump to another is stopped on a source's ([StrictSites]) unless the person pressed a link to it. */
    val site get() = siteOf(at)

    /** Each address the page asks for (on the window's thread): a video kept, a frame's page noted. */
    fun asked(u: String, referer: String? = null) {
        if (referer != null && (isVideoAddress(u) || isAudioAddress(u))) referers[u] = referer
        if (isVideoAddress(u) || isAudioAddress(u)) { if (u !in videos) videos += u }
        else if (isFrameAddress(u, at)) frames += u
    }
    /** The file a link pressed led to (a site's own Download, a file host's), while it is offered: its card is shown even where videos found aren't offered by themselves. */
    var pressedFile by mutableStateOf<String?>(null)
    /** A link led to a file at [u], [mime] and [name] as its server gives them: a video's or a song's is offered in the card (again, where it was put away), true; another kind isn't. */
    fun fileAt(u: String, mime: String?, name: String?): Boolean {
        val song = songFile(u, mime, name) ?: return false
        if (song) sounds += u
        videos -= u; videos += u
        pressedFile = u
        return true
    }
    /** A pop-up or a jump to [u] is stopped; one that is a video's or a song's file is what the person pressed Download for: offered. */
    fun stoppedAt(kind: BlockKind, u: String) { if (!((isVideoAddress(u) || isAudioAddress(u)) && fileAt(u, null, null))) stopped(kind, hostIn(u).orEmpty(), u) }
    fun went(u: String, title: String? = null) { if (u != at && u != pressedFile) pressedFile = null; at = u; title?.let { this.title = it } }
    fun named(t: String) { title = t }
    fun loaded(done: Boolean) { loading = !done }
    fun stopped(kind: BlockKind, host: String, url: String? = null) { blocked += Blocked(kind, host, url?.takeIf { hostIn(it) != null }) }
    /**
     * [b] is said with Open anyway: a jump whose address is known, and a window opened by a site that isn't one of the sources
     * ([StrictSites]), as a button there may open its next page so. Not an ad's, nor a source's: there it is an ad at every press.
     */
    fun offersAnyway(b: Blocked): Boolean = b.url != null && (b.kind == BlockKind.Jump ||
        b.kind == BlockKind.Popup && !StrictSites.on(at) && !AdShield.blocks(b.host) && FilterLists.now?.refusesPage(b.host) != true)
    /** The person wants the page [u] a jump was stopped to (Open anyway): it is gone to as an address typed is. One of a server on
     *  the ad blockers' lists has its site let through until the app closes, or it would come empty. */
    fun openAnyway(u: String) {
        val host = hostIn(u) ?: return
        if (AdShield.blocks(host) || FilterLists.now?.refusesPage(host) == true) { siteOf(u)?.let { FilterLists.passed += it }; shield(false) }
        go(u)
    }

    /** A video it played, as it is to be asked for. */
    suspend fun caught(video: String): Caught = caughtFrom(video, frames.toList(), at, runCatching { agent() }.getOrNull(), runCatching { cookies(video) }.getOrNull().orEmpty(), referers[video])

    /**
     * [content] over the page at [modifier]'s place in it (its bottom right, say): drawn in place where the page is StreamLah's own
     * drawing; where it lies above it (a Mac's), in a small window of its own floating over the page.
     */
    /** What is laid over it ([on] while it holds something); [keys]: it has the keyboard (a menu with its own search). */
    @Composable open fun Over(modifier: Modifier, on: Boolean, keys: Boolean = false, content: @Composable () -> Unit) { Box(modifier) { content() } }
    /** What is StreamLah's can be laid over the page ([Over]): where it is StreamLah's own drawing, or a window can float over it. */
    open val overlays: Boolean get() = !above
    /** Draws the page. On a remote, [toBar] is called when Up goes past its top, or Menu is pressed. */
    @Composable abstract fun Page(modifier: Modifier, toBar: () -> Unit)
    abstract fun focusPage()
    /** Back a page; false where it is at its first. */
    abstract fun back(): Boolean
    /** Forward again to a page gone back from; false where there is none. */
    open fun forward(): Boolean = false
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
    /** Called when the page itself is pressed or clicked (StreamLah's own drawing never hears it; a Mac's and Windows' pages are
     *  windows of their own): what is open over it, as the Downloads key's drawer, closes as a click outside it closes it. */
    var onPressed: (() -> Unit)? = null
    protected fun pressedPage() { onPressed?.invoke() }
    /** The page's width changed (a phone turned, and back): drawn to fit it again, not left zoomed as it was the other way (a
     *  YouTube video zoomed in and off to the side after landscape). Each platform's page also sets its own zoom back. */
    open fun turned() { evalQuietly(TURNED) }
    /** A script run where nothing is waited for. */
    protected open fun evalQuietly(script: String) {}
    /** Where a link opened with ⌘ (Ctrl) or the middle button goes: a new tab, where the page is one of the Browser's tabs. */
    var opensTab: ((String) -> Unit)? = null
    /** The person let its pop-ups through, or blocked them again. */
    open fun allowPopups(on: Boolean) { popups = on }
    /** [StrictSites] are others now: told where the page doesn't read them itself. */
    open fun strict(sites: Set<String>) {}
    /** Its ad blocking on (or off, on a site the person let ads on), where the page doesn't read [FilterLists.offOn] itself as it asks. */
    open fun shield(on: Boolean) {}
    /** It opens its own inspector (a computer's: Safari's Web Inspector, Chrome's DevTools); a phone's and a TV's are looked inside from a computer. */
    open val inspects: Boolean get() = false
    /** The page's own video floated, or back from floating ([PIP]): "in", "out", or "none" where it has none playing of its own (or
     *  can't float it: an Android page's), null where it couldn't be asked. */
    open suspend fun pictureInPicture(): String? = runCatching { eval(PIP) }.getOrNull()?.let(::unquote)
    open fun inspect() {}
    /** Asks as [agent] from now on (a source's site, as its extension asks: a check's pass is the browser's that met it). */
    open fun useAgent(agent: String) {}
}

/**
 * Websites opened inside a private space are as a browser's private window: their cookies and storage kept apart from the person's
 * own (only in memory where the platform can), let go when the space locks; nothing of them on the Browser's start. A site's check
 * for robots (Cloudflare's) is the person's own browser's still, so that what it lets through the sources see.
 */
object PrivatePages {
    /** The page opened now is a private space's: set as it is opened, read by the platform's page. */
    @kotlin.concurrent.Volatile var on = false
    /** What the platforms let go when the space locks (their private store), each added once. */
    private val forgetting = LinkedHashMap<String, () -> Unit>()
    fun onForget(who: String, f: () -> Unit) { forgetting[who] = f }
    fun forget() { forgetting.values.toList().forEach { runCatching { it() } } }
}

/** The page's own name and picture, as it gives them for sharing; its episode, where its address or name says. */
internal const val ABOUT = """(function(){ function m(k){ var e = document.querySelector('meta[property="'+k+'"], meta[name="'+k+'"]'); return e ? e.content : ''; }
  return JSON.stringify([m('og:title') || document.title || '', m('og:image') || '']); })()"""

/**
 * A source's site opened in the Browser's own page ([Store.visitPage]): from a source's ⋮, Home's failure, or the reader's Open the
 * site. Its page asks as the source's extension does ([agent]); closed, the cookies it left for [Screen.Site.url] are [done]'s (null
 * where this device's Browser has no page to show, the platform's plain one is then used).
 */
class SiteVisit(val agent: String?) { val done = kotlinx.coroutines.CompletableDeferred<Map<String, String>?>() }

/** A website opened (Extensions › Websites › Open the site): its page, the bar along its top, the shield, and a video it played offered to StreamLah's player. */
@Composable
fun SiteBrowser(s: Screen.Site, nav: Nav, tabs: TabsChrome? = null) {
    val store = LocalStore.current; val type = LocalType.current
    val site = store.websites.of(s.url)
    // The sites the person let ads on, where the pages can read them as they ask (before the first page opens).
    remember(store.prefs.browser.adsAllowed) { FilterLists.allowed = store.prefs.browser.adsAllowed.toSet() }
    var view by remember(s) { mutableStateOf(s.view) }
    var tried by remember(s) { mutableStateOf(s.view != null) }
    // The first time any website opens, the ad blockers' lists come first (card A): its first page is then opened with them.
    var readying by remember(s) { mutableStateOf<Readying?>(null) }
    var skipped by remember(s) { mutableStateOf(false) }
    // Added as a source, or no longer, while it is open: as it is now.
    val strict = store.websites.all.filter { it.site?.tvBox != true }.mapNotNull { siteOf(it.address) }.toSet() + setOfNotNull(s.visit?.let { siteOf(s.url) })
    LaunchedEffect(strict, view) { StrictSites.now = strict; view?.strict(strict) }
    LaunchedEffect(s) {
        if (s.view == null) {
            FilterLists.ready(store.platform, store.scope)
            // Not for a source's site: the person is in the middle of something (a chapter, a source's Home), the lists come meanwhile.
            if (FilterLists.now == null && FilterLists.fetching && s.visit == null) {
                readying = Readying.Coming
                kotlinx.coroutines.withTimeoutOrNull(60_000) { while (FilterLists.fetching && !skipped) delay(120) }
                if (!skipped) {
                    if (FilterLists.now != null) { readying = Readying.Done; delay(1100) }
                    else { readying = Readying.Failed; while (!skipped) delay(120) }
                }
                readying = null
            }
            // A source's site: the person's own cookies, never a private space's, as what it lets through goes to the source.
            PrivatePages.on = store.space != null && s.visit == null
            StrictSites.now = strict
            s.view = store.platform.siteView(s.url, site?.site?.popups == true)
            s.visit?.agent?.takeIf { it.isNotBlank() }?.let { a -> s.view?.let { v -> v.useAgent(a); v.go(s.url) } }
            view = s.view
            // None here: the platform's plain page instead.
            if (s.view == null && s.visit != null) { s.visit.done.complete(null); if (nav.visiting === s) nav.visiting = null; return@LaunchedEffect }
        }
        tried = true
    }
    val v = view
    if (v == null) {
        val r = readying
        Box(Modifier.fillMaxSize().ground(), Alignment.Center) { when {
            r != null -> ReadyingCard(r, hostIn(s.url) ?: s.url) { skipped = true }
            !tried -> Busy()
            else -> Column(Modifier.padding(24.dp), Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally) {
                val lacks = store.platform.siteLacks
                Txt(tr("Websites can't be opened on this device"), type.row, maxLines = 3)
                if (lacks != null) {
                    Txt(tr("They open with WebKitGTK, which this computer lacks. Install it, then open Streamlah again:"), type.body, maxLines = 6)
                    androidx.compose.foundation.text.selection.SelectionContainer { Txt(lacks, type.row, maxLines = 3) }
                }
                Button(tr("Back")) { tabs?.leave?.invoke() ?: nav.pop() }
            }
        } }
        return
    }
    SitePage(s, nav, v, site, tabs)
}

@Composable
private fun SitePage(s: Screen.Site, nav: Nav, view: SiteView, site: MediaServer?, tabs: TabsChrome?) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val scope = rememberCoroutineScope()
    // A source's site lies over the pages (Nav.visiting), not among them: closed by letting it go; what it opens goes beneath it, once it is closed.
    val leaveSite = { if (s.visit == null) nav.pop() else if (nav.visiting === s) nav.visiting = null }
    val push: (Screen) -> Unit = { to -> if (s.visit != null && nav.visiting === s) nav.visiting = null; nav.push(to) }
    LaunchedEffect(view.gone) { if (view.gone) { if (tabs != null && s.tab != null) store.closeTab(s.tab) else leaveSite() } }
    // Opened in a private space that has locked since: closed, as a private window is.
    // A source's site is opened with the person's own cookies (SiteVisit), so not as a private page.
    val openedIn = remember(s) { if (s.visit != null) null else store.space?.file?.id }
    LaunchedEffect(store.space?.file?.id) { if (tabs == null && openedIn != null && store.space?.file?.id != openedIn) nav.stack.remove(s) }
    // The shield's panel, open over the page: Back closes it first.
    var shield by remember { mutableStateOf(false) }
    // The ⋮ menu: a computer's dropdown, a phone's sheet, a television's panel.
    var menu by remember { mutableStateOf(false) }
    // Out of sight while something of StreamLah's is over it: a sheet, the shield's panel, a tab's (the switcher, the bookmarks, a find).
    // In front, or another of StreamLah's pages coming over it (Open in the drawer): then out of sight at once, it and what is laid over
    // it in windows of their own (a Mac's), not sliding away with the page beneath what comes (jerky, the page's window over it a moment).
    val onTop = if (s.visit != null) nav.visiting === s else nav.stack.lastOrNull().let { it === s || tabs != null && it == Screen.Browse }
    // Come back to (or first opened): what is laid over the page waits until the screen has slid into place, not jumping with it.
    var settled by remember { mutableStateOf(false) }
    LaunchedEffect(onTop) { settled = false; if (onTop) { delay(if (store.light) 0 else 450); settled = true } }
    val tabMenuOpen = BrowserSession.tabMenu != null
    LaunchedEffect(nav.sheet != null, nav.downloadAsk != null, shield, tabs?.over, onTop, menu, tabMenuOpen) { view.covered(nav.sheet != null || nav.downloadAsk != null || shield || tabs?.over == true || !onTop || (menu || tabMenuOpen) && !view.overlays) }
    // Kept while what it plays is over it; closed once it is left. A tab's, put out of sight while another tab is in front (what
    // it plays plays on), paused while a page of StreamLah's is over the Browser, let go when its tab closes or the Browser is left.
    DisposableEffect(view) { view.resume(); onDispose {
        // A source's site, closed: what it left goes to the source first ([Store.visitPage]), then the page goes.
        val visit = s.visit
        if (visit != null && nav.visiting !== s) store.scope.launch {
            val cookies = runCatching { view.cookies(s.url) }.getOrNull().orEmpty()
            if (cookies.isNotEmpty()) store.platform.passed(s.url, cookies, runCatching { view.agent() }.getOrNull())
            visit.done.complete(cookies); view.close()
        }
        else if (tabs == null) { if (s in nav.stack) view.pause() else view.close() }
        else if (Screen.Browse !in nav.stack || store.openTabs.tabs.none { it.id == s.tab }) s.tab?.let { BrowserSession.sleep(it) } ?: view.close()
        else if (nav.stack.lastOrNull() == Screen.Browse) view.covered(true) else view.pause()
    } }
    // Back: its page's own pages, then those its tab kept from before (a tab brought back has none of its own), then out.
    val back = { if (!view.back()) s.earlier.lastOrNull()?.let { view.go(it) } ?: (tabs?.leave?.invoke() ?: leaveSite()) }
    store.platform.BackHandler(true) { if (BrowserSession.tabMenu != null) BrowserSession.tabMenu = null else if (menu) menu = false else if (shield) shield = false else back() }
    // The pages before this one, as its tab keeps them: one gone to again is taken off, any other the one left is put on.
    var was by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(view.at) {
        val prev = was; was = view.at
        if (prev != null && pageOf(prev) != pageOf(view.at)) s.earlier = if (s.earlier.lastOrNull()?.let(::pageOf) == pageOf(view.at)) s.earlier.dropLast(1) else (s.earlier + prev).takeLast(20)
    }
    val barFocus = remember { FocusRequester() }
    val tv = store.platform.isTv || store.platform.keys
    LaunchedEffect(view) { delay(300); view.focusPage() }
    // What the lists hide on its site, in each page it goes to: once it begins, and again when it has loaded.
    val hostNow = hostIn(view.at)
    val adsAllowed = store.prefs.browser.adsAllowed
    val shieldOff = FilterLists.offOn(view.at)
    // (At each page: Open anyway lets the shield down before its page is there, and that page may send on to another site.)
    LaunchedEffect(shieldOff, view.at) { view.shield(!shieldOff) }
    LaunchedEffect(hostNow, view.at, view.loading, FilterLists.updated, adsAllowed) {
        val h = hostNow ?: return@LaunchedEffect
        if (view.loading) delay(700)
        if (FilterLists.offOn(view.at)) runCatching { view.eval(FilterLists.UNHIDE) }
        else FilterLists.now?.let { f -> runCatching { view.eval(f.hideScript(h)) } }
    }

    // Each page it comes to, once it has loaded and has its name: first among those opened lately on the Browser's start.
    LaunchedEffect(view.at, view.loading, view.title) { if (!view.loading) { delay(1500); store.openedPage(view.at, view.title.ifBlank { hostIn(view.at).orEmpty() }) } }
    // A video it played: offered once, the newest; Stay here puts it away until another comes.
    var put by remember { mutableStateOf<String?>(null) }
    // YouTube's own page of a video: its pieces carry no address to catch, so the video's own link is offered, its streams found
    // as it is played or kept (Store.youTubeVideo). Its address is read as it goes, for it moves from video to video without loading a page.
    var tubeAt by remember { mutableStateOf<String?>(null) }
    val onTube = hostIn(view.at)?.let { youTube(it) } == true
    LaunchedEffect(onTube) {
        tubeAt = null
        if (!onTube) return@LaunchedEffect
        while (true) {
            tubeAt = runCatching { view.eval("location.href")?.let { unquote(it) } }.getOrNull()?.takeIf { it.startsWith("http") } ?: view.at
            delay(1500)
        }
    }
    val tubeId = tubeAt?.let { youTubeId(it) }
    val tubeLink = tubeId?.let { "https://www.youtube.com/watch?v=$it" }
    // Offered each time its page is come to, whether it was downloaded before or not (the card says so); put away for this
    // visit by Stay here, or once a download of it begins here.
    // A website's audio file is offered as a song, unless the person said the Browser's are files alone (Settings › Downloads).
    val songsToo = store.music.saved.choices.fromBrowser
    val pageFiles = if (songsToo) view.videos else view.videos.filter { !view.isSong(it) }
    // Read as they are asked for, so that a master list is offered and not its sound's alone, the last its player asks for.
    LaunchedEffect(view) { snapshotFlow { view.videos.toList() }.collect { launch { view.readLists(store.platform) } } }
    val pageFile = view.whole.newest(pageFiles)
    val found = pageFile ?: tubeLink
    LaunchedEffect(found) { if (found != put) put = null }
    // Loaded again (Reload): offered again.
    LaunchedEffect(view.loading) { if (view.loading) put = null }
    // A link to a file pressed: its card comes, again where it was put away; put away or begun, it is over with.
    LaunchedEffect(view.pressedFile) { if (view.pressedFile != null) put = null }
    LaunchedEffect(put) { if (put != null) view.pressedFile = null }
    val pageVideo = (pageFile?.takeIf { it != put } ?: tubeLink?.takeIf { it != put })
    val pageSong = pageVideo != null && pageVideo != tubeLink && view.isSong(pageVideo)
    val offer = remember(pageVideo) { VideoOffer() }
    val keptVideo = pageVideo != null && store.downloads.all.any { d -> d.song == null && (d.data == pageVideo || directUrl(d.data) == pageVideo) }
    val keptMusic = pageVideo != null && (pageVideo == tubeLink && store.downloads.all.any { it.song?.key == "${YouTubeSound.SOURCE}|$tubeId" } || pageSong && store.downloads.all.any { it.song?.key == "${WebSound.SOURCE}|$pageVideo" })
    // The sizes of it downloaded before, each said Downloaded on its line.
    val keptHeights = if (pageVideo == null) emptySet() else store.downloads.all.filter { d -> d.song == null && (d.data == pageVideo || directUrl(d.data) == pageVideo) }.flatMap { listOf(it.size, it.quality) }.filter { it > 0 }.toSet()
    // A music site's (YouTube Music): Audio only first, and chosen.
    val musicSite = hostIn(view.at)?.let { it == "music.youtube.com" } == true
    // Downloads begun here (by their data, or a song's key, and whether music): said in the corner once they are in.
    val begun = remember { mutableStateListOf<Triple<String, Boolean, String>>() }
    var landed by remember { mutableStateOf<Landed?>(null) }
    val begunStates = begun.map { (k, m, _) -> store.downloads.all.firstOrNull { if (m) it.song?.key == k else it.data == k }?.let { it.state to it.why } }
    LaunchedEffect(begunStates) {
        begunStates.forEachIndexed { i, st ->
            if (st?.first == Saved2.Done || st?.first == Saved2.Failed) { val (k, m, n) = begun[i]; landed = Landed(n, m, if (st.first == Saved2.Failed) st.second ?: tr("Something went wrong") else null, song = store.downloads.all.firstOrNull { m && it.song?.key == k }?.song?.takeIf { it.source == WebSound.SOURCE }) }
        }
        begun.removeAll { b -> begunStates.getOrNull(begun.indexOf(b)).let { it == null || it.first == Saved2.Done || it.first == Saved2.Failed } }
    }
    LaunchedEffect(landed) { if (landed != null) { delay(9000); landed = null } }
    // While this page is in front its card says they are in; the foot of the screen doesn't say it again.
    val mine = if (onTop) begun.map { it.first }.toSet() else emptySet()
    DisposableEffect(mine) { store.downloads.shownElsewhere += mine; onDispose { store.downloads.shownElsewhere -= mine } }
    var drawer by remember { mutableStateOf(false) }
    // Offered as it is found, or (Settings › Browser › Offer videos found off) only while the Downloads key is open (closed, it goes too) or where a link to it was pressed.
    val offered = pageVideo?.takeIf { store.prefs.browser.offerVideos || drawer || it == view.pressedFile }
    // The Downloads key: its drawer, and the page's video offered again with it where it was put away (as long as the page has one).
    val toDrawer = { drawer = !drawer; if (drawer) { put = null; menu = false } }
    // A click on the page, outside the drawer: it closes.
    DisposableEffect(view) { view.onPressed = { drawer = false; menu = false }; onDispose { view.onPressed = null } }
    // A press in the drawer or what is shown with it, the video's card too (when it was pressed, its own window's or this one's), so a press of this
    // window's is known as outside it: taken for one outside, the card's Download closed the drawer, and the card with it, before the finger lifted.
    val inDrawer = remember { longArrayOf(-1) }
    // Where the bar's Downloads key is (in the screen's drawing): what it opens hangs beneath it.
    var keyAt by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    // And its ⋮ key: the menu hangs beneath it.
    var moreAt by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }

    // What the video offered is called, and its picture: the card waits for them (shown first as the bare site, it changed under
    // the eye), kept with the page for when it is come back to.
    var about by remember { mutableStateOf(s.aboutOf?.takeIf { it.first == pageVideo }?.second) }
    LaunchedEffect(about) { val a = about; if (a != null && pageVideo != null) s.aboutOf = pageVideo to a }
    LaunchedEffect(pageVideo) {
        if (pageVideo == null) return@LaunchedEffect
        s.aboutOf?.takeIf { it.first == pageVideo }?.let { about = it.second; return@LaunchedEffect }
        about = null
        if (pageVideo == tubeLink) {
            // Its name as the page says it by now, and YouTube's own picture of it.
            delay(1200)
            // (Asked of the page itself: an iPhone's is told its title only as a page loads, and YouTube goes from video to video without loading one.)
            val now = runCatching { kotlinx.coroutines.withTimeoutOrNull(1500) { view.eval("document.title") }?.let(::unquote) }.getOrNull()?.takeIf { it.isNotBlank() && it != "null" } ?: view.title
            val named = SiteReader.cleanName(now.ifBlank { "YouTube" }, view.at)
            val picture = "https://i.ytimg.com/vi/$tubeId/hqdefault.jpg"
            about = named to picture
            // Not in its title yet ("YouTube"): its name as YouTube says it, else every video would be kept under that one name.
            if (YouTubeSound.generic(named)) tubeId?.let { id -> YouTubeSound.ownName(store.platform, id) }?.let { (t, _) -> about = t to picture }
            return@LaunchedEffect
        }
        about = runCatching { kotlinx.coroutines.withTimeoutOrNull(2500) { view.eval(ABOUT) }?.let { t -> Json.parseToJsonElement(unquote(t)) as? kotlinx.serialization.json.JsonArray } }.getOrNull()?.let { a ->
            val n = (a.getOrNull(0) as? JsonPrimitive)?.contentOrNull.orEmpty()
            SiteReader.cleanName(n.ifBlank { view.title.ifBlank { hostIn(view.at) ?: "" } }, view.at) to (a.getOrNull(1) as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
        } ?: (SiteReader.cleanName(view.title.ifBlank { hostIn(view.at) ?: "" }, view.at) to null)
    }
    // A website's audio file as a song: its name and artist from the file's name, else the page's; its picture the page's.
    suspend fun songAt(video: String): Song {
        val c = view.caught(video)
        WebSound.caught[c.url] = c.headers
        return WebSound.songOf(c.url, view.at, about?.first ?: view.title, about?.second)
    }
    fun play(video: String) = scope.launch {
        if (view.isSong(video) && video != tubeLink) {
            // In Music's player, as any song, the page going on beneath it.
            val song = songAt(video); put = video
            store.music.player.play(listOf(song), 0); store.music.player.open = true
            return@launch
        }
        if (video == tubeLink) {
            val (name, poster) = about ?: (SiteReader.cleanName(view.title, view.at) to null)
            view.pause(); put = video
            push(Screen.Play(directTitle(video, name).copy(poster = poster), listOf(Episode(name, null, null, video, null, null, null)), 0, 0))
            return@launch
        }
        val whole = view.wholeOf(video)
        val c = view.caught(whole)
        val (name, poster) = about ?: (hostIn(view.at).orEmpty() to null)
        val number = Regex("(?i)(?:episode|ep)[\\s._/-]*(\\d{1,4})(?![0-9])").find(view.at.substringBefore('?') + " " + view.title)?.groupValues?.get(1)?.toIntOrNull()
        view.pause(); put = whole
        val source = store.websites.of(view.at)?.takeIf { it.site?.works == true }?.sourceId?.takeIf { id -> store.sources.any { it.id == id } }
        if (source != null) {
            // One of a website that is a source: its title, as its pages are; played again with what was caught here.
            store.websites.remember(view.at, listOf(c))
            val t = Title(name, view.at, source, poster)
            push(Screen.Play(t, listOf(Episode(number?.let { tr("Episode {1}", it) } ?: name, null, number, view.at, null, null, null)), 0, 0))
        } else {
            val t = directTitle(c.url, name).copy(poster = poster)
            push(Screen.Play(t, listOf(Episode(number?.let { tr("Episode {1}", it) } ?: name, null, number, directData(c.url, null, c.headers), null, null, null)), 0, 0))
        }
    }
    // Kept to watch offline, as Downie does: the stream as it was caught here (its site's referer, the browser's agent and cookies), under the page's
    // own name and picture, an episode where its address or name says one; in Downloads, and only in a private space where it was got in one.
    // Its sound alone, kept as a song of YouTube's: its name, its channel as the song's artist, its length, YouTube's picture of it.
    fun soundOnly() = scope.launch {
        val id = tubeId ?: return@launch
        val (name, poster) = about ?: (SiteReader.cleanName(view.title, view.at) to null)
        val said = runCatching { view.eval(TUBE_ABOUT)?.let { Json.parseToJsonElement(unquote(it)) as? kotlinx.serialization.json.JsonArray } }.getOrNull()
        val artist = (said?.getOrNull(0) as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        val seconds = (said?.getOrNull(1) as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 }
        // The song's own name and its artist's, as its video's name says them, else its channel's.
        // The page's title read before YouTube had put the video's in it ("YouTube"): its name as YouTube says it.
        val (called, by) = (if (YouTubeSound.generic(YouTubeSound.named(name, artist).first)) YouTubeSound.ownName(store.platform, id)?.let { (t, a) -> YouTubeSound.named(t, artist ?: a) } else null)
            ?: YouTubeSound.named(name, artist)
        val song = Song(id, called, YouTubeSound.SOURCE, artist = by, art = poster ?: "https://i.ytimg.com/vi/$id/hqdefault.jpg", ms = ((seconds ?: 0.0) * 1000).toLong(), keepable = true)
        store.downloads.addSongs(listOf(song))
        // In Music, in a playlist of its own: YouTube.
        store.music.keptFromYouTube(song)
        // The card folds away; said in the corner once it is in.
        begun += Triple(song.key, true, name); put = pageVideo
    }
    fun download(video: String) = scope.launch {
        if (view.isSong(video) && video != tubeLink) {
            // Into Music: Downloaded, and its Browser playlist, which goes to the person's other devices (each downloads it there too).
            val song = songAt(video)
            store.downloads.addSongs(listOf(song))
            store.music.keptFromBrowser(song)
            begun += Triple(song.key, true, song.title); put = video
            return@launch
        }
        if (video == tubeLink) {
            // At the size chosen in the card, as any film's is downloaded; that size the one chosen next time.
            val (name, poster) = about ?: (SiteReader.cleanName(view.title, view.at) to null)
            if (offer.chosen == AUDIO_ONLY) { soundOnly(); return@launch }
            val h = offer.heights?.getOrNull(offer.chosen) ?: store.prefs.downloadSize
            store.setPrefs { it.copy(downloadSize = h) }
            store.downloads.add(directTitle(video, name).copy(poster = poster), listOf(Episode(name, null, null, video, null, null, null)), true, poster, h)
            begun += Triple(video, false, name); put = video
            return@launch
        }
        val whole = view.wholeOf(video)
        val c = view.caught(whole)
        val (name, poster) = about ?: (hostIn(view.at).orEmpty() to null)
        val number = Regex("(?i)(?:episode|ep)[\\s._/-]*(\\d{1,4})(?![0-9])").find(view.at.substringBefore('?') + " " + view.title)?.groupValues?.get(1)?.toIntOrNull()
        val t = directTitle(c.url, name).copy(poster = poster)
        val data = directData(c.url, null, c.headers)
        store.downloads.add(t, listOf(Episode(number?.let { tr("Episode {1}", it) } ?: name, null, number, data, null, null, null)), number == null, poster, store.prefs.downloadSize)
        begun += Triple(data, false, name); put = whole
    }
    // Download: a YouTube video's asks which, in one list: its sizes, or its sound alone as a song in Music (Audio only, chosen at
    // once on a music site).
    fun offerDownload(video: String) {
        if (lockedVideo(video)) return
        if (video != tubeLink) { download(video); return }
        offer.step = OfferStep.Sizes
        if (offer.links == null && musicSite) offer.chosen = AUDIO_ONLY
        // Its streams: each size and how large it comes to with its sound, and its sound alone; the room left.
        if (offer.links == null) scope.launch {
            offer.free = withContext(Dispatchers.Default) { (store.platform.places().firstOrNull { it.path == store.prefs.downloadPlace } ?: store.platform.homePlace())?.let { store.platform.freeBytes(it.path) } ?: -1 }
            val all = runCatching { store.links(directTitle(video, about?.first), video).links }.getOrDefault(emptyList()).filter { it.type != "DASH" && it.url.startsWith("http") }
            offer.links = all
            val hs = all.map { it.quality }.filter { it in 144..4320 }.distinct().sortedDescending().take(5)
            if (offer.chosen != AUDIO_ONLY) offer.chosen = hs.indexOf(store.prefs.downloadSize).takeIf { it >= 0 } ?: hs.indexOfFirst { it <= 1080 }.coerceAtLeast(0)
            offer.heights = hs
            val sound = YouTubeSound.soundOf(all.flatMap { it.audio }.map { it.url }.distinct())
            val soundBytes = sound?.let { store.streamBytes(Stream("", it, 0, "VIDEO", emptyMap(), false), 0) } ?: -1
            offer.sound = soundBytes
            for (h in hs) launch { ranked(all, h, sound = soundsOf(store.prefs), files = -1).firstOrNull()?.let { f -> store.streamBytes(f, h).takeIf { it > 0 }?.let { offer.bytes[h] = it + soundBytes.coerceAtLeast(0) } } }
        }
    }

    // The latest pop-up stopped, said a moment at the top.
    val lastBlock = view.blocked.lastOrNull { it.kind != BlockKind.Request }
    var toast by remember { mutableStateOf<Blocked?>(null) }
    // Counted without the ad requests: each of those would show the last one again. A jump stays long enough to press Open anyway.
    val stops = view.blocked.count { it.kind != BlockKind.Request }
    // Down from the bar comes to its key, and Down again to the page.
    val jumpKey = remember { FocusRequester() }; var jumpFocused by remember { mutableStateOf(false) }
    val stopsSeen = remember(view) { intArrayOf(stops) }
    LaunchedEffect(view, stops) {
        toast = null
        if (stops <= stopsSeen[0]) return@LaunchedEffect
        stopsSeen[0] = stops; toast = lastBlock
        delay(if (lastBlock == null || !view.offersAnyway(lastBlock)) 2600 else if (store.platform.isTv) 15_000 else 8000)
        // The remote on its key as it goes: back to the page.
        val held = jumpFocused; toast = null; if (held) view.focusPage()
    }
    /** A jump stopped whose address is known: said where the page's cards are (over a Mac's page too), with Open anyway. */
    val jump = toast?.takeIf { view.offersAnyway(it) && !shield }
    val jumpCard = @Composable { m: Modifier -> jump?.let { b -> StoppedJump(b, m.onFocusChanged { jumpFocused = it.hasFocus }.onPreviewKeyEvent { e -> if (e.type == KeyEventType.KeyDown && e.key == Key.DirectionDown) { view.focusPage(); true } else false }, jumpKey) { toast = null; b.url?.let(view::openAnyway); view.focusPage() } } }
    // How to move on a television, a few seconds when it opens.
    var hint by remember { mutableStateOf(view.pointer) }
    LaunchedEffect(Unit) { delay(7000); hint = false }

    val host = hostIn(view.at).orEmpty()
    val home = { view.go(Regex("^https?://[^/?#]+").find(view.at)?.value?.plus("/") ?: s.url) }
    // The page's own picture, as it gives it for sharing: a bookmark's, and its tab's card in a phone's switcher.
    var pic by remember(view) { mutableStateOf<String?>(null) }
    LaunchedEffect(view.at, view.loading) { if (!view.loading) { delay(800); pic = runCatching { view.eval(ABOUT)?.let { t -> (Json.parseToJsonElement(unquote(t)) as? kotlinx.serialization.json.JsonArray)?.getOrNull(1)?.let { (it as? JsonPrimitive)?.contentOrNull }?.takeIf { it.startsWith("http") } } }.getOrNull() } }
    // Its tab's page, name and the pages before it, kept as they change (back as they were when the Browser opens again).
    LaunchedEffect(view.at, view.title, pic) { s.tab?.let { id -> delay(600); store.tabWent(id, view.at, view.title.ifBlank { hostIn(view.at)?.removePrefix("www.").orEmpty() }, s.earlier, pic) } }
    // The address typed in its place (pressed, or ⌘L), a find on the page (⌘F), and how large the page is drawn (⌘+ ⌘− ⌘0).
    val typing = remember { androidx.compose.foundation.text.input.TextFieldState() }
    var editing by remember { mutableStateOf(false) }
    var finding by remember { mutableStateOf(false) }
    val edit = { typing.edit { replace(0, length, view.at) }; editing = true }
    val find = { finding = true }
    val more = { menu = !menu; if (menu) drawer = false }
    // A video playing on the page (its own, or one a frame of it plays, that it caught): Picture in picture plays it in StreamLah's
    // player, floating (a page's own can't float in a computer's page as Safari's does). Only while one plays; nothing otherwise.
    var playing by remember(view) { mutableStateOf(false) }
    val offeredNow by rememberUpdatedState(pageVideo)
    LaunchedEffect(view, onTop) { while (onTop) { playing = runCatching { view.eval(PLAYING) }.getOrNull()?.let(::unquote).let { it == "p" || it == "n" && offeredNow != null }; delay(1500) } }
    val pip: (() -> Unit)? = if (!playing) null else ({
        menu = false
        // Its own video floated where the page can (a computer's, an iPhone's); else, or one a frame plays, in StreamLah's player.
        store.scope.launch {
            if (view.pictureInPicture().let { it == "in" || it == "out" }) return@launch
            val v = offeredNow ?: return@launch
            if (!store.platform.canFloat) return@launch
            play(v)
            kotlinx.coroutines.withTimeoutOrNull(5000) { while (nav.stack.lastOrNull() !is Screen.Play) delay(100) }; delay(800)
            if (nav.stack.lastOrNull() is Screen.Play) store.platform.float()
        }
    })
    // Its inspector (Safari's, Chrome's DevTools), where pages may be looked inside and this device opens it itself.
    val inspect: (() -> Unit)? = if (store.prefs.browser.inspect && view.inspects) ({ menu = false; view.inspect() }) else null
    // Translated into the person's language by the app's translator (Google, or their own AI); each page it goes to then too.
    // One at a time: pressed again (or another language chosen), the one on its way gives way to it; a quiet one (the page after,
    // what came later) waits for any on its way. How far one pressed is shows at the top of the page.
    var translating by remember(view) { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var translated by remember(view) { mutableStateOf<Float?>(null) }
    // Where Google turned one quiet away (it asks too much, for a while): none asked for half a minute.
    var restUntil by remember(view) { mutableStateOf(0L) }
    var runOf by remember(view) { mutableStateOf<Any?>(null) }
    val translateNow = { quiet: Boolean ->
        if (!quiet || (translating?.isActive != true && store.platform.now() >= restUntil)) {
            if (!quiet) { translating?.cancel(); translated = 0f }
            val run = Any(); runOf = run
            translating = scope.launch {
                // A pressed one given way to another: what it shows is the newer one's.
                val ok = try { translateSite(store, view, { !quiet || s.translated }) { if (!quiet && runOf === run) translated = it } } finally { if (!quiet && runOf === run) translated = null }
                if (!ok && quiet) restUntil = store.platform.now() + 30_000
                if (ok && !quiet) { s.translated = true; store.notice = tr("Translated to {1}", languageOfTranslation(store)) } else if (!quiet) store.notice = tr("This page couldn't be translated")
            }
        }
    }
    // Translated: each page it goes to too, as soon as it has loaded, and what comes into a page later (more of it shown, a page of
    // its own that changes without loading): every little while, its words not translated yet (none: nothing is sent).
    LaunchedEffect(view.at, view.loading) { if (s.translated && !view.loading) { delay(600); translateNow(true) } }
    LaunchedEffect(view, s.translated) { while (s.translated) { delay(2500); if (!view.loading) translateNow(true) } }
    // The page's language, where it isn't the one translated into (BrowserTranslate.kt): the address's sign lit, and each such page
    // offered (as the owner chose: every one, not a site's first), or translated at once where that was chosen.
    var foreign by remember(view) { mutableStateOf<String?>(null) }
    var transOffer by remember(view) { mutableStateOf(false) }
    LaunchedEffect(view.at, view.loading) {
        if (view.loading) { transOffer = false; return@LaunchedEffect }
        delay(900)
        val said = runCatching { view.eval(PAGE_LANGUAGE) }.getOrNull()
        val a = said?.let { runCatching { Json.parseToJsonElement(unquote(it)) as kotlinx.serialization.json.JsonArray }.getOrNull() }
        val lang = a?.let { pageLanguage((it.getOrNull(0) as? JsonPrimitive)?.contentOrNull.orEmpty(), (it.getOrNull(1) as? JsonPrimitive)?.contentOrNull.orEmpty()) }
            ?.takeIf { otherLanguage(it, browserTarget(store)) }
        foreign = lang
        if (lang == null) { transOffer = false; return@LaunchedEffect }
        if (s.translated) return@LaunchedEffect
        val b = store.prefs.browser
        if (b.autoTranslate == AutoTranslate.Every || b.autoTranslate == AutoTranslate.Chosen && lang in b.alwaysTranslate) { transOffer = false; translateNow(false); return@LaunchedEffect }
        transOffer = b.offerTranslate && lang !in b.neverOffer && hostIn(view.at)?.removePrefix("www.") !in b.neverOfferSites
    }
    // Left alone, it goes after a while (the sign in the address brings it back); a television's stays till Back.
    LaunchedEffect(transOffer, view.at) { if (transOffer && !store.platform.isTv) { delay(12_000); transOffer = false } }
    store.platform.BackHandler(transOffer && store.platform.isTv) { transOffer = false }
    val translateCard = @Composable { m: Modifier -> foreign?.takeIf { transOffer && !s.translated }?.let { lang ->
        val site = hostIn(view.at)?.removePrefix("www.").orEmpty()
        val always = lang in store.prefs.browser.alwaysTranslate
        TranslateOffer(languageSaid(lang), languageSaid(browserTarget(store)), always, store.platform.isTv, TranslateOfferDoes(
            translate = { transOffer = false; translateNow(false) },
            language = { chooseBrowserTarget(store, nav) { transOffer = false; translateNow(false) } },
            away = { transOffer = false },
            always = {
                store.setPrefs { p -> p.copy(browser = p.browser.copy(alwaysTranslate = if (always) p.browser.alwaysTranslate - lang else (p.browser.alwaysTranslate + lang).distinct(),
                    autoTranslate = if (!always && p.browser.autoTranslate == AutoTranslate.Never) AutoTranslate.Chosen else p.browser.autoTranslate)) }
                if (!always) { transOffer = false; translateNow(false) }
            },
            neverLanguage = { store.setPrefs { p -> p.copy(browser = p.browser.copy(neverOffer = (p.browser.neverOffer + lang).distinct())) }; transOffer = false; store.notice = tr("It won't be offered again") },
            neverSite = { store.setPrefs { p -> p.copy(browser = p.browser.copy(neverOfferSites = (p.browser.neverOfferSites + site).distinct())) }; transOffer = false; store.notice = tr("It won't be offered again") },
        ), m)
    } }
    // The website of the page shown now, not of the one the tab opened on: a tab opened on a source and gone on to another site offers that one.
    val what = { val here = store.websites.of(view.at); MoreWhat(
        host = host.removePrefix("www."), title = view.title, icon = here?.site?.icon,
        newTab = tabs?.let { t -> { t.newTab() } },
        marked = store.marked(view.at), mark = { store.mark(view.at, view.title, pic, !store.marked(view.at)) },
        showMarks = tabs?.let { t -> { t.showMarks() } }, marks = store.marks, openMark = { m -> view.go(m.url) },
        barShown = if (tabs != null && top(store, wide) && !store.platform.isTv) store.prefs.browser.marksBar else null,
        toggleBar = { store.setPrefs { it.copy(browser = it.browser.copy(marksBar = !it.browser.marksBar)) } },
        downloads = { toDrawer() },
        pip = pip,
        zoom = if (top(store, wide)) s.zoom else null,
        zoomTo = { z -> s.zoom = z; if (z == 1f) store.scope.launch { runCatching { view.eval(zoomScript(1f)) } } },
        find = if (store.platform.isTv) null else find,
        translateTo = languageOfTranslation(store), translated = s.translated,
        languages = browserLanguages(deviceTranslateCode(store.platform.language)), language = browserTarget(store), deviceLanguage = deviceTranslateCode(store.platform.language),
        setLanguage = { code -> menu = false; store.setPrefs { it.copy(browser = it.browser.copy(translateTo = code)) }
            // Chosen, the page is translated into it at once, as Chrome's; one translated already from its own words again (those
            // translated before are passed over by a translation's look for words).
            scope.launch { if (s.translated) runCatching { view.eval(UNTRANSLATE) }; translateNow(false) } },
        translate = { if (s.translated) { s.translated = false; store.scope.launch { runCatching { view.eval(UNTRANSLATE) } } } else translateNow(false) },
        home = if (tabs != null) home else null,
        // A source turned off offers it again (added, it is on again), as a Discord user looked for it on YouTube's they had turned off.
        addSource = if (here?.site?.works == true && !here.off) null else ({ store.websites.look(view.at)?.let { store.notice = it } ?: push(Screen.Extensions(Kind.Websites)) }),
        pinned = if (store.space != null) null else store.pinned(view.at),
        pin = { val at = view.at; if (store.pinned(at)) store.pinSite(at, view.title, false) else { store.pinSite(Regex("^https?://[^/?#]+").find(at)?.value?.plus("/") ?: at, store.websites.of(at)?.shown ?: hostIn(at)?.removePrefix("www.").orEmpty(), true); store.notice = tr("Added to the start page") } },
        tabPinned = s.tab?.let { id -> store.openTabs.tabs.firstOrNull { it.id == id }?.pinned },
        pinTab = { s.tab?.let { id -> store.pinTab(id, store.openTabs.tabs.firstOrNull { it.id == id }?.pinned != true) } },
        muted = if (siteMuted(view.at)) true else if (playing) false else null,
        mute = { muteSite(view.at, !siteMuted(view.at)) },
        copy = if (store.platform.isTv) null else ({ if (store.platform.copy(view.at)) store.notice = tr("Copied") }),
        openElsewhere = if (store.platform.isTv) null else ({ store.platform.openPage(view.at) }),
        share = if (top(store, wide)) null else ({ if (!store.platform.shareText(view.at) && store.platform.copy(view.at)) store.notice = tr("Copied") }),
        inspect = inspect,
        // Its site's cookies gone, asked first (Lims, Discord: a check or a sign-in stuck, without clearing the app's data); never a
        // private space's page, whose cookies go as it locks.
        clearCookies = if (openedIn != null) null else ({
            menu = false
            val at = view.at; val named = siteOf(at) ?: host
            nav.sheet = Sheet(tr("Clear {1}'s cookies?", named), tr("Sign-ins and sessions on {1} will reset, and a check such as Cloudflare's may be asked for again. The page then loads again.", named),
                listOf(tr("Cancel") to {}, tr("Clear cookies") to { store.scope.launch { store.forgetCookies(at); store.notice = tr("{1}'s cookies cleared", named); view.reload() } }))
        }),
        settings = { menu = false; push(Screen.Setting(Part.Browser)) },
    ) }
    // Its site muted (Mute site): its videos and sounds silent, again on each page it loads; heard again once it isn't.
    val mutedNow = siteMuted(view.at)
    LaunchedEffect(view, view.at, view.loading, mutedNow) { if (mutedNow || view.at.startsWith("http")) runCatching { view.eval(if (mutedNow) MUTE else UNMUTE) } }
    LaunchedEffect(view.at, view.loading, s.zoom) { if (s.zoom != 1f) runCatching { view.eval(zoomScript(s.zoom)) } }
    val press: (KeyPress) -> Boolean = { p -> when (p.k) { "pip" -> { pip?.invoke(); true }; "inspect" -> { inspect?.invoke(); inspect != null }; else -> sitePress(p, store, view, s, edit, find, { finding = false; editing = false; menu = false }, pic, back, top(store, wide)) } }
    DisposableEffect(press) { BrowserKeys.page = press; onDispose { if (BrowserKeys.page === press) BrowserKeys.page = null } }
    DisposableEffect(view, tabs != null) { view.opensTab = if (tabs != null) { u -> store.openTab(u, behind = true); store.notice = tr("Opened in a new tab") } else null; onDispose { view.opensTab = null } }
    val keyDown = Modifier.onPreviewKeyEvent { e -> if (e.type == KeyEventType.KeyDown && e.key == Key.DirectionDown && top(store, wide)) { if (jump != null) scope.launch { jumpKey.take() } else view.focusPage(); true } else false }
    // Its address: the site's picture, a lock where it is https, its host and the page's name; the shield's count at its end.
    // What the app says (Already there, Downloading…) in the address's place a moment, where the page lies above StreamLah's drawing (it is drawn beneath).
    val said = store.notice?.takeIf { view.above }
    val address = @Composable { m: Modifier -> if (editing) AddressField(typing, m, { t -> browserGoes(t, store.prefs)?.let { view.go(it) }; editing = false; view.focusPage() }) { editing = false } else if (said != null) {
        Box(m.height(40.dp).background(Color.White.copy(alpha = if (Ink.light) .5f else .06f), RoundedCornerShape(20.dp)).padding(horizontal = 14.dp), Alignment.CenterStart) {
            Txt(said, type.small.copy(color = Ink.ivory, fontWeight = FontWeight.Bold), maxLines = 1)
        }
    } else {
        Row(m.height(40.dp).clip(RoundedCornerShape(20.dp)).pressable(20.dp) { edit() }.background(Color.White.copy(alpha = if (Ink.light) .5f else .06f), RoundedCornerShape(20.dp)).padding(start = 8.dp, end = 4.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Logo(site?.site?.icon ?: "https://$host/favicon.ico", site?.shown ?: host, 22.dp)
            if (openedIn != null) Txt(tr("Private"), type.small.copy(color = Color(0xFFB79CFF), fontWeight = FontWeight.Bold), Modifier.background(Color(0xFF8E6CFF).copy(alpha = .22f), RoundedCornerShape(8.dp)).padding(horizontal = 6.dp, vertical = 2.dp))
            else if (view.at.startsWith("https:")) Icon(Icons.lock, 13.dp, Ink.mute)
            Column(Modifier.weight(1f)) {
                Txt(host.removePrefix("www."), type.label, maxLines = 1)
                // Being translated (Translate this page): how far, in the page's name's place (never under the page, as a Mac's is).
                val part = translated
                if (part != null) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Txt(tr("Translating this page…") + "  ${(part * 100).toInt()}%", type.small.copy(color = Ink.pandan), maxLines = 1)
                    Box(Modifier.weight(1f).height(3.dp).background(Color.White.copy(alpha = .12f), RoundedCornerShape(2.dp))) {
                        Box(Modifier.fillMaxWidth(part.coerceIn(.04f, 1f)).fillMaxHeight().background(Ink.pandan, RoundedCornerShape(2.dp)))
                    }
                }
                else view.title.takeIf { it.isNotBlank() && it != host }?.let { Txt(it, type.small, maxLines = 1) }
            }
            // The page is in another language (or translated): its sign, the offer again, or the page as it was.
            if (foreign != null || s.translated) Box(Modifier.size(32.dp).clip(RoundedCornerShape(16.dp)).pressable(16.dp) {
                if (s.translated) { s.translated = false; store.scope.launch { runCatching { view.eval(UNTRANSLATE) } } } else transOffer = !transOffer
            }.background(if (s.translated) Ink.pandan.copy(alpha = .16f) else Color.Transparent, RoundedCornerShape(16.dp)).semantics { contentDescription = if (s.translated) tr("Show the original") else tr("Translate this page") }, Alignment.Center) {
                Icon(Icons.translate, 16.dp, if (s.translated || transOffer) Ink.pandan else Ink.mute)
            }
            // A computer's and a television's: its bookmark, a star that fills in the accent (a phone's is in its menu).
            if (top(store, wide)) StarKey(store, view.at, view.title, pic)
            // A phone's tab: Reload at the address's end, its key taken by the tabs.
            if (tabs != null && !top(store, wide)) RoundKey(Icons.refresh, tr("Reload"), Modifier.size(32.dp), flat = true) { view.reload() }
            val n = view.blocked.size
            // Where the person let the site's ads through: the shield greyed, and saying so.
            val hue = if (shieldOff) Ink.mute else shieldHue
            val said = if (shieldOff) tr("Ads let through on {1}", view.site.orEmpty()) else tr("{1} ads blocked", n)
            Row(Modifier.pressable(16.dp) { shield = true }.height(32.dp).background(hue.copy(alpha = .16f), RoundedCornerShape(16.dp)).border(1.dp, hue.copy(alpha = .28f), RoundedCornerShape(16.dp)).padding(horizontal = 10.dp)
                .semantics { contentDescription = said }, Arrangement.spacedBy(5.dp), Alignment.CenterVertically) {
                Icon(Icons.shield, 15.dp, hue)
                if (wide || !shieldOff) Txt(if (wide) said else n.toString(), type.small.copy(color = hue, fontWeight = FontWeight.Bold))
            }
        }
    } }
    // A private space's: the bar's edge in its violet.
    val privateRing = if (openedIn != null) Modifier.border(1.dp, Color(0xFF8E6CFF).copy(alpha = .6f), RoundedCornerShape(26.dp)) else Modifier
    // Leaving it: a cross, first and set apart from the page's own keys, so it reads as closing the site, not clearing the address.
    val leave = @Composable { m: Modifier -> RoundKey(Icons.close, tr("Close"), m, lit = true) { tabs?.leave?.invoke() ?: leaveSite() } }
    val apart = @Composable { Box(Modifier.size(1.dp, 22.dp).background(Ink.line)) }
    // A computer's and a television's: one glass bar along the top.
    val bar = @Composable { m: Modifier ->
        // A computer's tabs: their strip above it (the cross that leaves the Browser at its start), the bookmarks under it.
        Column(m.fillMaxWidth().clearOfTop(), Arrangement.spacedBy(6.dp)) {
        tabs?.strip?.invoke()
        Box(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().glassy(RoundedCornerShape(26.dp)).then(privateRing).padding(horizontal = 6.dp, vertical = 5.dp).focusGroup().then(keyDown), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                if (tabs == null) { leave(Modifier.focusRequester(barFocus)); apart() }
                RoundKey(Icons.back, tr("Back"), if (tabs != null) Modifier.focusRequester(barFocus) else Modifier) { back() }
                RoundKey(Icons.forward, tr("Go forward")) { view.forward() }
                RoundKey(Icons.refresh, tr("Reload")) { view.reload() }
                address(Modifier.weight(1f))
                DownloadsKey(store, drawer, Modifier.onGloballyPositioned { keyAt = it.boundsInRoot() }.pressedIn(inDrawer), here = found != null && !lockedVideo(found), onClick = toDrawer)
                if (tabs == null) RoundKey(Icons.home, tr("The site's home")) { home() }
                RoundKey(Icons.dots, tr("More"), Modifier.onGloballyPositioned { moreAt = it.boundsInRoot() }.pressedIn(inDrawer)) { more() }
            }
            Loading(view.loading, Modifier.align(Alignment.BottomCenter).padding(horizontal = 26.dp))
        }
        if (finding) FindBar(view) { finding = false; view.focusPage() }
        tabs?.marksBar?.invoke()
        }
    }
    // A phone's: a glass dock at the bottom, in reach of the thumb; its address above its keys, the cross first among them.
    val dock = @Composable { m: Modifier ->
        Column(m.fillMaxWidth().navigationBarsPadding().padding(horizontal = 10.dp, vertical = 8.dp).glassy(RoundedCornerShape(26.dp)).then(privateRing).padding(6.dp).focusGroup(), Arrangement.spacedBy(4.dp)) {
            if (finding) FindBar(view) { finding = false; view.focusPage() }
            Box {
                address(Modifier.fillMaxWidth())
                Loading(view.loading, Modifier.align(Alignment.BottomCenter).padding(horizontal = 18.dp))
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 2.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                leave(Modifier.focusRequester(barFocus))
                apart()
                RoundKey(Icons.back, tr("Back"), flat = true) { back() }
                RoundKey(Icons.forward, tr("Go forward"), flat = true) { view.forward() }
                // A tab's: how many tabs, the way to them (the site's home and Reload elsewhere: its menu, the address's end).
                if (tabs != null) tabs.count() else RoundKey(Icons.home, tr("The site's home"), flat = true) { home() }
                DownloadsKey(store, drawer, Modifier.pressedIn(inDrawer), here = found != null && !lockedVideo(found), onClick = toDrawer)
                if (tabs == null) RoundKey(Icons.refresh, tr("Reload"), flat = true) { view.reload() }
                RoundKey(Icons.dots, tr("More"), flat = true) { more() }
            }
        }
    }
    val card = @Composable { m: Modifier -> offered?.takeIf { about != null }?.let { v ->
        val fromTube = v == tubeLink
        val q = if (fromTube) 0 else qualityOfAddress(v)
        val tags = buildList {
            if (q > 0) add("${q}p" to true)
            if (fromTube) add("YouTube" to false)
            else fileTag(v)?.let { add(it to false) }
            view.whole.all(pageFiles).size.let { if (it > 1) add(counted(it, "stream") to false) }
        }
        OfferCard(offer, about?.first ?: host, about?.second, tags, keptVideo, keptMusic, tv,
            OfferDoes(play = { drawer = false; play(v) }, download = { offerDownload(v) }, begin = { download(v) }, away = { put = v; view.focusPage() }), m.pressedIn(inDrawer),
            sound = fromTube, musicFirst = musicSite, keptHeights = keptHeights, locked = !fromTube && lockedVideo(v), song = !fromTube && view.isSong(v))
    } }
    // Beneath the Downloads key, over the page: what is downloading (the key's drawer), what came in, and the offer; sliding
    // down from the key as it comes, up into it as it goes, whole (its size the same throughout: a Mac's window of it holds still).
    // A computer's menu hangs from ⋮ as the drawer does from its key, in the same place over the page.
    val drop = menu && top(store, wide) && !store.platform.isTv
    // A tab's menu (right-clicked on a computer's strip): hanging from its tab, over the page as ⋮'s does.
    val tabMenu = BrowserSession.tabMenu?.takeIf { tabs != null && top(store, wide) }
    val tabMenuOf = tabMenu?.let { m -> store.openTabs.tabs.firstOrNull { it.id == m.first } }
    LaunchedEffect(tabMenu != null) { if (tabMenu != null) { menu = false; drawer = false } }
    val offeringTranslation = transOffer && foreign != null && !s.translated
    val cornered = tabMenuOf != null || drop || drawer || landed != null || jump != null || offered != null && about != null || offeringTranslation
    val corner = @Composable { m: Modifier ->
        androidx.compose.animation.AnimatedVisibility(cornered, m.clipToBounds(),
            enter = if (store.light) androidx.compose.animation.EnterTransition.None else androidx.compose.animation.slideInVertically { -it } + androidx.compose.animation.fadeIn(),
            exit = if (store.light) androidx.compose.animation.ExitTransition.None else androidx.compose.animation.slideOutVertically { -it } + androidx.compose.animation.fadeOut()) {
        if (tabMenuOf != null) TabDrop(store, tabMenuOf, store.platform.deviceName.startsWith("Mac"), { BrowserSession.tabMenu = null }, Modifier.pressedIn(inDrawer))
        else if (drop) MoreDrop(what(), store.platform.deviceName.startsWith("Mac"), { menu = false }, Modifier.pressedIn(inDrawer)) else Column(Modifier, Arrangement.spacedBy(8.dp), Alignment.End) {
            if (drawer) DownloadsDrawer(store, nav, Modifier.width(340.dp).pressedIn(inDrawer)) { drawer = false }
            landed?.let { l -> LandedLine(l, { landed = null; if (l.music) push(Screen.OwnMusic(YOUTUBE_LIST)) else { leaveSite(); nav.stack.clear(); nav.showDownloads() } }, { landed = null }, Modifier.width(340.dp).pressedIn(inDrawer), add = l.song?.let { x -> { landed = null; addToSheet(store, nav, listOf(x)) } }) }
            jumpCard(Modifier.width(340.dp).pressedIn(inDrawer))
            translateCard(Modifier.width(340.dp).pressedIn(inDrawer))
            card(Modifier.width(340.dp))
        }
        }
    }
    // Its place in a box [at] (in the screen's drawing): its right edge the key's, its top just beneath it.
    val density = androidx.compose.ui.platform.LocalDensity.current
    fun under(at: androidx.compose.ui.geometry.Rect?): Modifier = with(density) {
        // A tab's menu: its left edge the tab's.
        val k = tabMenu?.second?.let { r -> androidx.compose.ui.geometry.Rect(r.left, r.top, r.left + TAB_MENU_WIDTH.toPx(), r.bottom) } ?: (if (drop) moreAt else null) ?: keyAt
        if (k == null || at == null) Modifier.padding(12.dp)
        // Moved up past the box's top where the key is above it (the page's box begins beneath the bar).
        else Modifier.padding(end = (at.right - k.right).coerceAtLeast(0f).toDp()).offset(y = (k.bottom - at.top).toDp() + 8.dp)
    }
    var pageAt by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    // Turned (its width another, the first width aside): the page drawn to fit again, once the turn has settled.
    val pageWidth = pageAt?.width?.toInt()
    var widthWas by remember(view) { mutableStateOf<Int?>(null) }
    LaunchedEffect(pageWidth) { if (pageWidth == null) return@LaunchedEffect; val was = widthWas; widthWas = pageWidth; if (was != null && was != pageWidth) { delay(350); view.turned() } }
    var screenAt by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    // Where a phone's dock begins: its ⋮ drawer rises from there.
    var dockTop by remember { mutableStateOf<Float?>(null) }

    val atTop = top(store, wide)
    // As they are now, for the press that closes them (its handler is made once).
    val dropNow by rememberUpdatedState(drop)
    // A browser's Reload keys: ⌘R on a Mac, Ctrl+R elsewhere (the page's own, while it has the keyboard, are its helper's).
    Box(Modifier.fillMaxSize().background(Color.Black).onGloballyPositioned { screenAt = it.boundsInRoot() }.pointerInput(Unit) {
        // Pressed anywhere outside the drawer and its key (the bar, the tabs, the page's place): it closes, as a menu does.
        awaitPointerEventScope { while (true) {
            val e = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Final)
            if (e.type != androidx.compose.ui.input.pointer.PointerEventType.Press) continue
            val c = e.changes.firstOrNull() ?: continue
            if (drawer && c.uptimeMillis != inDrawer[0] && keyAt?.contains(c.position) != true) drawer = false
            if (dropNow && c.uptimeMillis != inDrawer[0] && moreAt?.contains(c.position) != true) menu = false
            // Read as it is now: another tab right-clicked has just put its own.
            BrowserSession.tabMenu?.let { m -> if (c.uptimeMillis != inDrawer[0] && !m.second.contains(c.position)) BrowserSession.tabMenu = null }
        } }
    }.onPreviewKeyEvent { e ->
        // A browser's keys, as Chrome's (⌘ on a Mac, Ctrl elsewhere): Reload, the address, a bookmark, Back and Forward, find, size.
        e.type == KeyEventType.KeyDown && pressOf(e, store.platform)?.let(BrowserKeys::press) == true
    }) {
        if (view.above || !atTop) Column(Modifier.fillMaxSize().then(if (atTop) Modifier.padding(10.dp) else Modifier), Arrangement.spacedBy(if (atTop) 10.dp else 0.dp)) {
            if (atTop) bar(Modifier) else Box(Modifier.fillMaxWidth().clearOfTop())
            Box(Modifier.weight(1f).fillMaxWidth().onGloballyPositioned { pageAt = it.boundsInRoot() }) {
                view.Page(Modifier.fillMaxSize()) { scope.launch { barFocus.take() } }
                // A computer's: beneath the Downloads key, over the page (in a window of its own over a Mac's page).
                if (atTop && view.overlays && onTop && settled) view.Over(Modifier.align(Alignment.TopEnd).then(under(pageAt)), cornered, keys = drop || tabMenuOf != null) { corner(Modifier) }
                // A phone's: over the page, above the dock.
                if (!atTop && view.overlays) Column(Modifier.align(Alignment.BottomCenter).padding(12.dp).widthIn(max = 380.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
                    // While a video's sizes are listed it steps aside: with both there was no room for the list's Download. Back once that is pressed.
                    if (drawer && !(offered != null && offer.step == OfferStep.Sizes)) DownloadsDrawer(store, nav, Modifier.fillMaxWidth().pressedIn(inDrawer)) { drawer = false }
                    landed?.let { l -> LandedLine(l, { landed = null; if (l.music) push(Screen.OwnMusic(YOUTUBE_LIST)) else { leaveSite(); nav.stack.clear(); nav.showDownloads() } }, { landed = null }, Modifier.fillMaxWidth().pressedIn(inDrawer), add = l.song?.let { x -> { landed = null; addToSheet(store, nav, listOf(x)) } }) }
                    jumpCard(Modifier.fillMaxWidth().pressedIn(inDrawer))
                    translateCard(Modifier.fillMaxWidth().pressedIn(inDrawer))
                    card(Modifier.fillMaxWidth())
                }
            }
            // Where nothing can be laid over the page (an iPhone's): beneath it.
            if (!view.overlays) Box(Modifier.fillMaxWidth().padding(horizontal = if (atTop) 0.dp else 10.dp, vertical = if (atTop) 0.dp else 6.dp), if (atTop) Alignment.CenterEnd else Alignment.Center) { corner(Modifier) }
            if (!atTop) dock(Modifier.onGloballyPositioned { dockTop = it.boundsInRoot().top })
        } else {
            // A television's: the page whole beneath the bar.
            view.Page(Modifier.fillMaxSize().clearOfTop().padding(top = 72.dp)) { scope.launch { barFocus.take() } }
            bar(Modifier.padding(horizontal = 14.dp, vertical = 9.dp))
            corner(Modifier.align(Alignment.TopEnd).then(under(screenAt)))
        }
        toast?.takeIf { !shield && jump == null }?.let { b -> Box(Modifier.fillMaxWidth().clearOfTop().padding(top = if (atTop) 76.dp else 12.dp), Alignment.TopCenter) {
            Row(Modifier.glassy(RoundedCornerShape(18.dp)).padding(horizontal = 14.dp, vertical = 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Icon(Icons.shield, 14.dp, shieldHue)
                Txt(if (b.kind == BlockKind.Jump) tr("Stopped a jump to {1}", b.host) else tr("Blocked a pop-up to {1}", b.host), type.small.copy(color = Ink.ivory), maxLines = 1)
            }
        } }
        if (hint && offered == null) Box(Modifier.fillMaxSize().padding(bottom = 18.dp), Alignment.BottomCenter) {
            Txt(tr("Arrows move the pointer · OK presses · Menu: the bar · Back: back a page"), type.small.copy(color = Ink.ivory), Modifier.glassy(RoundedCornerShape(16.dp)).padding(horizontal = 14.dp, vertical = 8.dp), 2)
        }
        if (shield) ShieldPanel(store, view, site, atTop) { shield = false }
        // A phone's: rising from just above the dock, the address still in sight.
        if (!atTop) MoreSheet(what(), menu, with(density) { (screenAt?.bottom?.minus(dockTop ?: screenAt!!.bottom) ?: 0f).coerceAtLeast(0f).toDp() }) { menu = false }
        else if (store.platform.isTv) MorePanel(what(), menu) { menu = false }
    }
}

/** Its bar along the top (a computer's, a television's, a wide screen's), else a phone's dock at the bottom. */
internal fun top(store: Store, wide: Boolean) = wide || store.platform.isTv

/** A thin line moving along under the address while the page loads. */
@Composable
internal fun Loading(on: Boolean, modifier: Modifier) {
    if (!on) return
    val t = androidx.compose.animation.core.rememberInfiniteTransition()
    val x by t.animateFloat(0f, 1f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(1100)))
    BoxWithConstraints(modifier.fillMaxWidth().height(2.dp)) {
        val w = maxWidth * .3f
        Box(Modifier.offset(x = (maxWidth + w) * x - w).width(w).fillMaxHeight().background(Brush.horizontalGradient(listOf(Color.Transparent, Ink.pandan, Color.Transparent)), RoundedCornerShape(1.dp)))
    }
}

/** Round as the bar's buttons are: a sign, its name said for those who can't see it. [flat]: no ground of its own (the dock's keys); [lit]: the cross that leaves. */
@Composable
internal fun RoundKey(icon: androidx.compose.ui.graphics.vector.ImageVector, said: String, modifier: Modifier = Modifier, flat: Boolean = false, lit: Boolean = false, onClick: () -> Unit) =
    Box(modifier.pressable(20.dp, onClick = onClick).size(40.dp).then(if (flat) Modifier else Modifier.background(if (lit) Color.White.copy(alpha = if (Ink.light) .7f else .12f) else Ink.raised, RoundedCornerShape(20.dp))).semantics { contentDescription = said }, Alignment.Center) { Icon(icon, if (lit) 17.dp else 19.dp) }

@Composable
private fun Tag(text: String, lit: Boolean) {
    val type = LocalType.current
    Txt(text, type.small.copy(color = if (lit) Ink.pandan else Ink.mute, fontWeight = FontWeight.Bold), Modifier.background(if (lit) Ink.pandan.copy(alpha = .14f) else Ink.line, RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 3.dp))
}

/** The first open's card: the ad blockers' lists coming, then ready (a tick a moment, the site opening by itself), or not come. */
enum class Readying { Coming, Done, Failed }

@Composable
private fun ReadyingCard(r: Readying, host: String, open: () -> Unit) {
    val type = LocalType.current; val store = LocalStore.current
    val go = remember { FocusRequester() }
    LaunchedEffect(r) { if (store.platform.isTv || store.platform.keys) go.take() }
    // No sizes come with what is fetched: the bar goes on a little within each list, and jumps as each comes.
    var crept by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(r) { while (r == Readying.Coming) { delay(200); crept = (crept + (.98f - crept) * .03f) } }
    val part = if (r == Readying.Done) 1f else maxOf(FilterLists.progress, minOf(crept, if (FilterLists.progress < .62f) .6f else .88f))
    val shown by androidx.compose.animation.core.animateFloatAsState(part)
    Column(Modifier.padding(24.dp).widthIn(max = 400.dp).fillMaxWidth().glassy(RoundedCornerShape(26.dp)).padding(22.dp).focusGroup(), Arrangement.spacedBy(14.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(48.dp).background((if (r == Readying.Failed) Ink.mute else shieldHue).copy(alpha = .16f), RoundedCornerShape(24.dp)), Alignment.Center) {
                Icon(if (r == Readying.Done) Icons.check else Icons.shield, 24.dp, if (r == Readying.Failed) Ink.mute else shieldHue)
            }
            Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
                Txt(when (r) { Readying.Coming -> tr("Getting ad blocking ready"); Readying.Done -> tr("Ad blocking is ready"); Readying.Failed -> tr("Ad blocking isn't ready yet") }, type.row, maxLines = 2)
                Txt(when (r) {
                    Readying.Coming -> tr("Only this once: the lists Chrome's ad blockers use")
                    Readying.Done -> tr("About {1} ad and tracker servers blocked. Updated each week by itself", groupedNumber((FilterLists.servers + 500) / 1000 * 1000))
                    Readying.Failed -> tr("The lists couldn't be downloaded. Streamlah's own shorter list blocks ads for now, and it tries again next time")
                }, type.small, maxLines = 4)
            }
        }
        if (r != Readying.Failed) Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f).height(6.dp).background(Ink.line, RoundedCornerShape(3.dp))) {
                Box(Modifier.fillMaxWidth(shown.coerceIn(.02f, 1f)).fillMaxHeight().background(shieldHue, RoundedCornerShape(3.dp)))
            }
            Txt("${(shown * 100).toInt()}%", type.small.copy(color = Ink.ivory, fontWeight = FontWeight.Bold))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Txt(host, type.small, Modifier.weight(1f), 1)
            when (r) {
                Readying.Coming -> Button(tr("Open the site now"), modifier = Modifier.focusRequester(go)) { open() }
                Readying.Done -> Txt(tr("Opening"), type.small.copy(color = shieldHue))
                Readying.Failed -> Button(tr("Open the site"), Icons.globe, Look.Primary, Modifier.focusRequester(go)) { open() }
            }
        }
    }
}

/** A page's jump, or a window it would open, stopped: said, and opened all the same where the person wants it. */
@Composable
private fun StoppedJump(b: Blocked, modifier: Modifier, key: FocusRequester, open: () -> Unit) {
    Row(modifier.overPage(RoundedCornerShape(20.dp)).padding(horizontal = 12.dp, vertical = 10.dp).focusGroup(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Icon(Icons.shield, 16.dp, shieldHue)
        Txt(if (b.kind == BlockKind.Jump) tr("Stopped a jump to {1}", b.host) else tr("Blocked a pop-up to {1}", b.host), LocalType.current.small.copy(color = Ink.ivory), Modifier.weight(1f), 3)
        Button(tr("Open anyway"), modifier = Modifier.focusRequester(key)) { open() }
    }
}

/** What the shield stopped on it, by kind, over the page; its pop-ups let through (kept for the site), or blocked again. */
@Composable
private fun ShieldPanel(store: Store, view: SiteView, site: MediaServer?, atTop: Boolean, close: () -> Unit) {
    val type = LocalType.current
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { first.take() }
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .5f)).pointerInput(Unit) { detectTapGestures { close() } }, if (atTop) Alignment.TopEnd else Alignment.BottomCenter) {
        Column(Modifier.clearOfTop().navigationBarsPadding().padding(if (atTop) 16.dp else 10.dp).padding(top = if (atTop) 64.dp else 0.dp).widthIn(max = 420.dp).fillMaxWidth()
            .background(Ink.panel, RoundedCornerShape(28.dp)).border(1.dp, Ink.line, RoundedCornerShape(28.dp)).pointerInput(Unit) { detectTapGestures { } }.padding(20.dp).focusGroup(), Arrangement.spacedBy(14.dp)) {
            val n = view.blocked.size
            val where = view.site.orEmpty()
            val off = where in store.prefs.browser.adsAllowed
            val hue = if (off) Ink.mute else shieldHue
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(52.dp).background(hue.copy(alpha = .16f), RoundedCornerShape(26.dp)), Alignment.Center) { Icon(Icons.shield, 26.dp, hue) }
                Column(Modifier.weight(1f)) {
                    Txt(if (off) tr("Ads let through on {1}", where) else tr("{1} ads blocked", n), type.title.copy(color = if (off) Ink.ivory else shieldHue), maxLines = 2)
                    Txt(tr("On {1}, since it was opened", hostIn(view.at).orEmpty()), type.small, maxLines = 2)
                }
            }
            val by = view.blocked.groupBy { it.kind }
            Column(Modifier.fillMaxWidth().background(Ink.raised, RoundedCornerShape(18.dp))) {
                listOf(
                    BlockKind.Request to { k: Int -> if (k == 1) tr("{1} ad request", k) else tr("{1} ad requests", k) },
                    BlockKind.Popup to { k: Int -> if (k == 1) tr("{1} pop-up", k) else tr("{1} pop-ups", k) },
                    BlockKind.Jump to { k: Int -> if (k == 1) tr("{1} jump to another site", k) else tr("{1} jumps to other sites", k) },
                ).forEachIndexed { i, (k, said) ->
                    if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(Ink.line))
                    val l = by[k].orEmpty()
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                        Box(Modifier.size(8.dp).background(if (l.isEmpty()) Ink.line else shieldHue, RoundedCornerShape(4.dp)))
                        Column(Modifier.weight(1f)) {
                            Txt(said(l.size), type.label.copy(color = if (l.isEmpty()) Ink.mute else Ink.ivory), maxLines = 1)
                            if (l.isNotEmpty()) Txt(l.map { it.host }.distinct().take(3).joinToString(listComma()), type.small, maxLines = 1)
                        }
                    }
                }
            }
            Txt(when {
                FilterLists.updated > 0 -> tr("Filter lists: EasyList and EasyPrivacy, updated {1}", ago(store.platform.now() - FilterLists.updated))
                FilterLists.fetching -> tr("Getting the filter lists…")
                else -> tr("Filter lists couldn't be fetched. Only Streamlah's own list is used")
            }, type.small, maxLines = 3)
            val on = view.popups
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(if (on) tr("Block this site's pop-ups again") else tr("Allow this site's pop-ups"), modifier = Modifier.fillMaxWidth().focusRequester(first)) {
                    view.allowPopups(!on)
                    site?.let { s -> store.scope.launch { store.websites.popups(s, !on) } }
                }
                // A site that stops working with an ad blocker (it says one was found): its ads let through, kept for the site, and synced.
                if (where.isNotEmpty()) Button(if (off) tr("Block ads on this site again") else tr("Let ads through on this site"), modifier = Modifier.fillMaxWidth()) {
                    store.setPrefs { p -> p.copy(browser = p.browser.copy(adsAllowed = if (off) p.browser.adsAllowed - where else (p.browser.adsAllowed + where).distinct())) }
                    FilterLists.passed -= where
                    FilterLists.allowed = store.prefs.browser.adsAllowed.toSet()
                    view.shield(off); view.reload(); close()
                }
                Button(tr("Close"), modifier = Modifier.fillMaxWidth()) { close() }
            }
        }
    }
}

/** A YouTube page's channel and its video's length in seconds, as the page shows them now (its own site's and its phones'). */
private const val TUBE_ABOUT = """JSON.stringify([((document.querySelector('ytd-watch-metadata #owner #channel-name a, ytd-video-owner-renderer #channel-name a, .slim-owner-channel-name, ytm-slim-owner-renderer .slim-owner-bylines h3') || {}).textContent || ''), String((document.querySelector('video') || {}).duration || '')])"""
internal fun unquote(t: String): String = if (t.startsWith("\"")) runCatching { Json.parseToJsonElement(t).jsonPrimitive.content }.getOrDefault(t) else t

/** The shield's colour: green, as what was kept out. */
internal val shieldHue get() = if (Ink.light) Color(0xFF1E8A5F) else Color(0xFF5FE3B5)

/** Said where a computer's website is in a window of its own (Windows'): here, as the languages are read from here. */
internal fun ownWindowSaid() = tr("Opened in a window of its own")

/** The page's zoom set back to fit its width (its viewport's largest scale held at 1 a moment, then as it was), and its own
 *  layout told the window changed size. */
internal const val TURNED = "(function(){try{var m=document.querySelector('meta[name=viewport]');if(m){var c=m.getAttribute('content')||'';m.setAttribute('content',c+',maximum-scale=1.0');setTimeout(function(){m.setAttribute('content',c)},300)}window.dispatchEvent(new Event('resize'))}catch(e){}})()"

/** Its presses noted in [at] (when, by the pointer's clock), before anything in it takes them. */
private fun Modifier.pressedIn(at: LongArray) = pointerInput(Unit) {
    awaitPointerEventScope { while (true) { val e = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial); if (e.type == androidx.compose.ui.input.pointer.PointerEventType.Press) e.changes.firstOrNull()?.let { at[0] = it.uptimeMillis } } }
}

/** Settings' Sites with ads let through (the shield's Let ads through on this site): one pressed has its ads blocked again. */
internal fun editAdSites(store: Store, nav: Nav) {
    val now = store.prefs.browser.adsAllowed
    nav.sheet = Sheet(tr("Sites with ads let through"), if (now.isEmpty()) tr("None") else null,
        now.map { site -> tr("Remove {1}", site) to { store.setPrefs { p -> p.copy(browser = p.browser.copy(adsAllowed = p.browser.adsAllowed - site)) }; FilterLists.allowed = store.prefs.browser.adsAllowed.toSet() } })
}

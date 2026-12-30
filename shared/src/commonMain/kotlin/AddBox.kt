package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The one Add box, open ([Nav.adding]): a link of any kind, a short code, or words to search for (Du5ht, from Yorin's).
 * [media]: opened from a category's Sources, what is installed shows there too. [link]: typed into one of Extensions' own fields.
 * [given]: a link opened from outside the app. [placing]: installed extensions (their keys), to say where they show.
 */
@Immutable data class Adding(val media: Media? = null, val link: String? = null, /** The Extensions tab it was opened on: what is typed is read as that tab read it ([meant]). */ val kind: Kind? = null, val given: Link? = null, val placing: List<String>? = null, /** Made anew (Try another link): the box as it opened. */ val n: Int = 0)

/** What a link turned out to be: read, nothing kept yet. */
sealed interface LinkIs {
    /** A list of extensions; [ticked] those a link named. */
    class OfList(val repo: Repo, val kind: Kind, val had: Boolean, val ticked: Set<String> = emptySet()) : LinkIs
    class OfAddon(val addon: Addon, val had: Boolean) : LinkIs
    class OfNuvio(val list: NuvioList, val had: Boolean) : LinkIs
    class OfMusic(val list: MusicList, val had: Boolean) : LinkIs
    class OfPlaylist(val url: String, val had: Boolean) : LinkIs
    /** A web page that is none of the others: a website to look at. */
    class OfSite(val url: String, val had: Boolean, /** A TVBox link: its services, as one source ([TvBox]). */ val box: Boolean = false) : LinkIs
    /** A directory for Discover (AIOlist's): lists it names, none of them installed by it; [inUse] where Discover reads it already. */
    class OfDirectory(val url: String, val lists: Int, val inUse: Boolean) : LinkIs
    /** A shared set, a party, a sync code or a friend's: asked about as such links are. */
    class OfLink(val raw: String) : LinkIs
    /** A Kotatsu plugin in a form that can't be opened here; [alike] where Gekkoushi's has most of the same sites. */
    class Unopened(val alike: Boolean) : LinkIs
    class Unknown(val why: String) : LinkIs
}

/** Typed as an address: a scheme, or a dot with no spaces (keiyoushi.github.io/…). */
fun looksLikeLink(t: String): Boolean { val s = t.trim(); return "://" in s || (' ' !in s && '.' in s.trim('.') && s.length > 3) }
/** One word that may be a list's short code (CloudStream's cutt.ly, py.md with "!"). */
fun looksLikeCode(t: String) = Regex("^!?[A-Za-z0-9_-]{3,40}$").matches(t.trim())

/** What the box can take, said under its field: each lights up as a link is typed (a guess) and once it is read (sure). */
enum class Takes(val kind: Kind?) {
    CloudStream(Kind.CloudStream), Stremio(Kind.Stremio), Nuvio(Kind.Nuvio), Mihon(Kind.Manga), Aniyomi(Kind.Aniyomi), Novels(Kind.Novels), Mangayomi(Kind.Mangayomi),
    Aidoku(Kind.Aidoku), Kotatsu(Kind.Kotatsu), Yorin(Kind.Yorin), Sora(Kind.Sora), Vega(Kind.Vega), SkyStream(Kind.SkyStream), Music(Kind.Music), Live(null), TvBox(null), Websites(Kind.Websites);
    /** Apps by their names; Mihon's lists by Mihon's, not "Manga"; Live TV's playlists by Live TV. */
    val label get() = when (this) { Mihon -> "Mihon"; Live -> tr("Live TV"); TvBox -> "TVBox"; else -> kind!!.label }
}

/** What a link seems to be by its look alone, before it is read: lit faintly while it is typed. Null where it doesn't say. */
fun guessed(t: String): Takes? {
    val s = t.trim().lowercase()
    if (!looksLikeLink(s)) return null
    return when {
        s.startsWith("stremio://") -> Takes.Stremio
        s.startsWith("nuvio://") || "nuvio" in s -> Takes.Nuvio
        s.startsWith("lnreader://") || "lnreader" in s || "tsundoku" in s || "ireader" in s -> Takes.Novels
        s.startsWith("cloudstreamrepo://") || "cloudstream" in s -> Takes.CloudStream
        "skystream" in s -> Takes.SkyStream
        "aniyomi" in s -> Takes.Aniyomi
        "aidoku" in s -> Takes.Aidoku
        "mangayomi" in s -> Takes.Mangayomi
        "kotatsu" in s || s.substringBefore('?').endsWith(".jar") -> Takes.Kotatsu
        "vega" in s -> Takes.Vega
        "yorin" in s -> Takes.Yorin
        // Not "sora" alone: CloudStream's SoraStream is another thing.
        SoraParts.address(s) != null || "sora-modules" in s || s.substringBefore('?').endsWith("/modules.json") -> Takes.Sora
        // Aniyomi's lists are named as Mihon's are (yuzono/anime-repo).
        "anime" in s && isMangaList(s) -> Takes.Aniyomi
        "keiyoushi" in s || "tachiyomi" in s || "mihon" in s || s.substringBefore('?').endsWith("index.min.json") -> Takes.Mihon
        s.substringBefore('?').let { it.endsWith(".m3u") || it.endsWith(".m3u8") } -> Takes.Live
        s.substringBefore('?').let { it.endsWith("/manifest.json") || it.endsWith("/configure") } -> Takes.Stremio
        s.substringBefore('?').let { it.endsWith("repo.json") || it.endsWith("plugins.json") } -> Takes.CloudStream
        else -> null
    }
}

/** What a link was found to be, as the box's words say it; null where it is nothing to add. */
fun takesOf(f: LinkIs): Takes? = when (f) {
    is LinkIs.OfList -> Takes.entries.firstOrNull { it.kind == f.kind }
    is LinkIs.OfAddon -> Takes.Stremio
    is LinkIs.OfNuvio -> Takes.Nuvio
    is LinkIs.OfMusic -> Takes.Music
    is LinkIs.OfPlaylist -> Takes.Live
    is LinkIs.OfSite -> if (f.box) Takes.TvBox else Takes.Websites
    is LinkIs.Unopened -> Takes.Kotatsu
    else -> null
}

/** The app a list is made for, by its name (Mihon's, LNReader's…): names stay as they are. */
fun listWord(r: Repo, k: Kind) = when (k) { Kind.Manga -> "Mihon"; Kind.Novels -> if (r.ireader) "IReader" else if (r.hostNovel) "Tsundoku" else "LNReader"; else -> k.label }

/**
 * What [input] is, read without keeping anything: app links first (nothing fetched), then a short code, then the address read
 * once: a list of any kind, a Stremio add-on, a Nuvio list, music sources or a playlist by what it holds; a GitHub repository's
 * page by the lists in it; an add-on's own page by its manifest; and only then, any other web page, a website.
 */
/**
 * What is typed, as the tab the box was opened on reads it: on Vega's a maker's name or a GitHub repository is their list's
 * manifest, on Kotatsu's a GitHub repository is its latest .jar, on SkyStream's a short code is SkyStream's before CloudStream's.
 */
suspend fun Store.meant(t: String, kind: Kind?): String = when (kind) {
    Kind.Vega -> if (looksLikeCode(t) || "github.com/" in t || "add-source" in t) VegaParts.address(t) else t
    Kind.Kotatsu -> kotatsuAddress(t)
    Kind.SkyStream -> if (looksLikeCode(t) && !looksLikeLink(t)) listAddresses(t, true).firstOrNull() ?: t else t
    else -> t
}.trim()

suspend fun Store.whatIs(input: String): LinkIs = withTimeoutOrNull(60_000) { withContext(Dispatchers.Default) { read(input.trim()) } } ?: LinkIs.Unknown(tr("{1} didn't answer. Try again in a moment", hostIs(input)))

/** What a link opened from outside brings: read as typed would be, those it names ticked. */
suspend fun Store.whatIs(l: Link): LinkIs = withTimeoutOrNull(60_000) { withContext(Dispatchers.Default) {
    when (l.gives) {
        Gives.List -> KotatsuParts.unopened(l.address)?.let { LinkIs.Unopened(it) } ?: placesOf(l.address).firstNotNullOfOrNull { asList(it, l) } ?: LinkIs.Unknown(tr("That link is not a list of extensions"))
        Gives.Addon -> asAddon(l.address) ?: LinkIs.Unknown(tr("That address is not a Stremio add-on"))
        Gives.Nuvio -> asNuvio(l.address) ?: LinkIs.Unknown(tr("That address is not a Nuvio list"))
        Gives.Music -> asMusic(l.address) ?: LinkIs.Unknown(tr("That isn't a list of music sources"))
        else -> LinkIs.OfLink(l.address)
    }
} } ?: LinkIs.Unknown(tr("{1} didn't answer. Try again in a moment", hostIs(l.address)))

/**
 * Why an address gave nothing, where its server said there is nothing (404, 410): a GitHub repository gone (or made private),
 * else nothing at that address any more. Null where it was something else (no answer, busy).
 */
internal suspend fun Store.goneWhy(address: String, t: Throwable?): String? {
    val code = t?.message?.takeIf { it.startsWith("HTTP ") }?.removePrefix("HTTP ")?.trim()?.toIntOrNull() ?: return null
    if (code != 404 && code != 410) return null
    val repo = Regex("^https?://(?:raw\\.githubusercontent\\.com|github\\.com)/([^/?#]+)/([^/?#]+)").find(address.trim())
    if (repo != null) {
        val (owner, name) = repo.destructured
        val gone = try { platform.follow("https://github.com/$owner/$name"); false } catch (e: CancellationException) { throw e } catch (e: Throwable) { e.message == "HTTP 404" }
        if (gone) return tr("The GitHub repository {1} is gone or private", "$owner/$name")
    }
    return tr("Nothing is at that address. The list may have moved or been taken down")
}

private fun hostIs(u: String) = u.trim().substringAfter("://").substringBefore('/').ifEmpty { u.trim() }

/** A directory, by what its address gave: {"lists":[…]}, naming at least one. */
private fun Store.directoryIn(url: String, text: String): LinkIs.OfDirectory? {
    if (!text.trimStart().startsWith("{") || !Regex("\"lists\"\\s*:").containsMatchIn(text)) return null
    val lists = Directory.read(url, text)?.takeIf { it.isNotEmpty() } ?: return null
    return LinkIs.OfDirectory(url, lists.size, prefs.directory == url)
}
private suspend fun Store.asDirectory(url: String): LinkIs.OfDirectory? =
    try { platform.follow(url).second.let { directoryIn(url, it) } } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }

private suspend fun Store.read(t: String): LinkIs {
    if (t.isEmpty()) return LinkIs.Unknown(tr("That link isn't one Streamlah knows"))
    parseLink(t)?.let { l -> return when (l.gives) { Gives.List, Gives.Addon, Gives.Nuvio -> whatIs(l); else -> LinkIs.OfLink(t) } }
    // Other apps' own ways of naming a list (lnreader://, skystream://): where they lead.
    val scheme = t.substringBefore("://", "").lowercase()
    if (scheme.isNotEmpty() && scheme != "http" && scheme != "https") return placesOf(t).firstNotNullOfOrNull { asList(it) } ?: LinkIs.Unknown(tr("That link isn't one Streamlah knows"))
    // A short code: CloudStream's, then SkyStream's.
    if (looksLikeCode(t) && !t.contains('.')) {
        val places = listOfNotNull(ownCodes[t.lowercase()]) + listAddresses(t) + listAddresses(t, sky = true)
        // Else a directory's code, as Discover takes one (AIOlist's): given here, it is said so, not "no list".
        return places.distinct().firstNotNullOfOrNull { asList(it) } ?: places.distinct().firstNotNullOfOrNull { asDirectory(it) } ?: LinkIs.Unknown(shortsBlocked(places) ?: tr("No list by the code “{1}”", t))
    }
    val a = listAddresses(t).firstOrNull() ?: return LinkIs.Unknown(tr("That link isn't one Streamlah knows"))
    KotatsuParts.unopened(t)?.let { return LinkIs.Unopened(it) }
    // Read by its address alone: a Kotatsu plugin, a Mihon (or Aidoku) list.
    // An index.min.json's newer index.pb first, else itself: many lists have only the one.
    if (KotatsuParts.isPlugin(a) || isMangaList(a)) return placesOf(t).firstNotNullOfOrNull { asList(it) } ?: LinkIs.Unknown(tr("That link is not a list of extensions"))
    // A GitHub repository's page: the lists such repositories keep, and a Kotatsu plugin's latest release.
    KotatsuParts.repository(t)?.let { (owner, name) ->
        val raw = "https://raw.githubusercontent.com/$owner/$name"
        val jar = runCatching { kotatsuAddress(t) }.getOrNull()?.takeIf { it != t }
        val tries = listOfNotNull(jar, "$raw/main/repo.json", "$raw/master/repo.json", /* IReader's, its older one still in repo. */ "$raw/repov2/index.min.json", "$raw/repo/index.pb", "$raw/repo/index.json", "$raw/repo/index.min.json", "$raw/main/index.min.json", "$raw/main/manifest.json", "$raw/main/plugins.min.json", "$raw/main/modules.json")
        return tries.firstNotNullOfOrNull { asList(it) } ?: /* Mornye's. */ asMusic("$raw/main/registry.json") ?: LinkIs.Unknown(tr("No list was found in that repository"))
    }
    // One of the services TVBox links name, by its own API's address: such a source of one.
    if (websites.can && TvBox.apiAddress(a) != null) websiteAddress(a)?.let { return LinkIs.OfSite(it, websites.has(it, true), box = true) }
    // Nothing there (404) is said so, not "didn't answer": trying again wouldn't help.
    val text = try { platform.follow(a).second } catch (e: CancellationException) { throw e } catch (t: Throwable) { asTvBox(a)?.let { return it }; return LinkIs.Unknown(goneWhy(a, t) ?: tr("{1} didn't answer. Try again in a moment", hostIs(a))) }
    val head = text.trimStart().take(400)
    if (head.startsWith("#EXTM3U")) return LinkIs.OfPlaylist(a, saved.playlists.any { it.url == a })
    MusicLists.parse(a, text)?.let { l -> return LinkIs.OfMusic(l, saved.musicLists.any { it.url == l.url }) }
    // A TVBox link: its services as one source, looked at as a website is.
    if (websites.can && TvBox.isConfig(text)) websiteAddress(a)?.let { return LinkIs.OfSite(it, websites.has(it, true), box = true) }
    if (head.startsWith("{") || head.startsWith("[")) return directoryIn(a, text) ?: asList(a) ?: LinkIs.Unknown(tr("That link is not a list of extensions"))
    // A page: an add-on's own (its /configure), a Nuvio list's, else a website.
    asAddon(a)?.let { return it }
    // Many TVBox links give a browser an empty page, or one of their own: asked again as such an app asks.
    asTvBox(a)?.let { return it }
    if (websites.can) websiteAddress(a)?.let { return LinkIs.OfSite(it, websites.has(it)) }
    return LinkIs.Unknown(tr("That link isn't one Streamlah knows"))
}

/** [a] where it is a TVBox link, asked for as TVBox's apps ask ([TvBox.at]). */
private suspend fun Store.asTvBox(a: String): LinkIs? = if (!websites.can || TvBox.at(platform, a) == null) null else websiteAddress(a)?.let { LinkIs.OfSite(it, websites.has(it, true), box = true) }

/** [place] read as a list: one of a kind it isn't (a Stremio add-on, a Nuvio list) is that; null where it is none. */
private suspend fun Store.asList(place: String, l: Link? = null): LinkIs? = try {
    val r = readList(place)
    val ticked = if (l == null || l.plugins.isEmpty()) emptySet() else named(r.plugins, l).filter { adult || !it.forAdults }.map { it.internalName }.toSet()
    LinkIs.OfList(r, kindOfList(r), saved.repos.any { it.url.trimEnd('/') == r.url.trimEnd('/') }, ticked)
} catch (e: CancellationException) { throw e } catch (e: Store.Elsewhere) { if (e.nuvio) asNuvio(e.url) else asAddon(e.url) } catch (e: Store.Unrun) { LinkIs.Unknown(e.message) } catch (_: Throwable) { null }

private suspend fun Store.asAddon(input: String): LinkIs? = try {
    // Its own page, where it is set up, is beside its manifest.
    val base = addonBase(input).removeSuffix("/configure")
    parseAddon(base, platform.fetch("$base/manifest.json"))?.let { LinkIs.OfAddon(it, saved.addons.any { a -> a.base == base }) }
        ?: parseNuvio(nuvioAddress(input), platform.fetch(nuvioAddress(input)))?.let { LinkIs.OfNuvio(it, saved.nuvio.any { n -> n.url == it.url }) }
} catch (e: CancellationException) { throw e } catch (_: Throwable) { null }

private suspend fun Store.asNuvio(input: String): LinkIs? = try {
    val u = nuvioAddress(input)
    parseNuvio(u, platform.fetch(u))?.let { LinkIs.OfNuvio(it, saved.nuvio.any { n -> n.url == u }) }
} catch (e: CancellationException) { throw e } catch (_: Throwable) { null }

private suspend fun Store.asMusic(input: String): LinkIs? = listAddresses(input).firstNotNullOfOrNull { a ->
    runCatching { MusicLists.parse(a, platform.fetch(a)) }.getOrNull()?.let { LinkIs.OfMusic(it, saved.musicLists.any { m -> m.url == it.url }) }
}

/** What can be had from [r] here, as its page offers them: none marked NSFW outside a private space. */
fun Store.offeredOf(r: Repo): List<PluginInfo> {
    val have = installedOf(r).map { it.info.internalName }.toSet()
    return r.plugins.filter { p -> (Directory.offered(r.url, p) || p.internalName in have) && (adult || !p.forAdults || p.internalName in have) }
}

/** The broad kinds a list's extensions carry, as the source picker says them (Movies, Series, Anime…): a few, the most first. */
private fun carries(r: Repo): List<String> {
    val types = r.plugins.flatMap { it.tvTypes.orEmpty() }
    return kinds.map { (k, t) -> k to types.count { it in t } }.filter { it.second > 0 }.sortedByDescending { it.second }.take(3).map { it.first }
}

/** The box itself: beside the page, or up from the bottom of a phone. */
@Composable
fun BoxScope.AddPanel(a: Adding, nav: Nav, slide: Modifier) {
    val store = LocalStore.current; val type = LocalType.current
    val scope = rememberCoroutineScope()
    fun close() { if (nav.adding == a) { nav.adding = null; nav.closedSheet++ } }
    val text = remember { TextFieldState().apply { a.link?.let { setTextAndPlaceCursorAtEnd(it) } } }
    var found by remember { mutableStateOf<LinkIs?>(null) }
    var reading by remember { mutableStateOf(false) }
    // What the link was read to be: lit with a tick a moment under the field before its card comes.
    var lit by remember { mutableStateOf<Takes?>(null) }
    // Installed now, by their keys: where they show is said and can be changed ([PlacesStep]).
    var placed by remember { mutableStateOf(a.placing) }
    // A website being looked at from here: its card is the Websites tab's, here.
    var looking by remember { mutableStateOf(false) }
    val field = remember { FocusRequester() }
    fun read(t: String) {
        if (reading || t.isBlank()) return
        // Opened on Websites: a site is what is meant, looked at at once, as that tab did.
        if (a.kind == Kind.Websites && looksLikeLink(t)) { store.websites.look(t.trim())?.let { store.notice = it } ?: run { looking = true }; return }
        reading = true
        scope.launch { try {
            val r = store.whatIs(store.meant(t, a.kind))
            takesOf(r)?.let { lit = it; if (!store.light) delay(750) }
            // A TVBox link: known for what it is, so its services are asked at once, their card here.
            if (r is LinkIs.OfSite && r.box && store.websites.look(r.url, box = true) == null) { looking = true; return@launch }
            found = r
        } finally { reading = false } }
    }
    LaunchedEffect(Unit) {
        when { a.given != null -> { reading = true; try { found = store.whatIs(a.given) } finally { reading = false } }
            a.link != null -> read(a.link)
            placed == null -> field.take() }
    }
    // Shared sets, parties and the rest: asked about as such links are, over the page.
    LaunchedEffect(found) { (found as? LinkIs.OfLink)?.let { store.offer(it.raw); close() } }
    // The site kept (or left): the box has done its part.
    val site = store.websites.looking
    LaunchedEffect(site == null) { if (looking && site == null) close() }
    store.platform.BackHandler(true) { if (looking) store.websites.stopLooking() else if (found != null && placed == null && a.given == null && a.link == null) { found = null; lit = null } else close() }
    val f = found
    val tall = placed != null || f is LinkIs.OfList || looking || (f == null && !reading && !looksLikeLink(text.text.toString()) && text.text.isNotBlank())
    Drawer(::close, slide, 560.dp, .9f, tall = .9f, fit = !tall, grows = true, modifier = Modifier.padding(bottom = 16.dp), arrangement = Arrangement.spacedBy(10.dp)) {
        val p = placed
        when {
            p != null -> PlacesStep(p, a.media, nav, ::close)
            looking && site != null -> Box(Modifier.padding(horizontal = 20.dp).weight(1f).verticalScroll(rememberScrollState())) { Looking(site, nav) }
            reading && a.given != null -> Column(Modifier.padding(horizontal = 24.dp, vertical = 20.dp), Arrangement.spacedBy(14.dp)) {
                Txt(tr("Opened from a link"), type.title)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) { Busy(); Txt(tr("Reading the link"), type.label) }
            }
            f is LinkIs.OfList -> ListCard(f, a, nav, onInstalled = { placed = it }, onClose = ::close)
            f != null -> OtherCard(f, a, nav, onLook = { url -> if (store.websites.look(url) == null) looking = true }, onClose = ::close)
            else -> BoxField(a, text, field, nav, reading, lit, ::read, ::close)
        }
    }
}

/**
 * The field, and what is under it. At the top, the accent's glow, a raised + and what the box is for; the field with Paste and
 * its round Add in one bar. Under it what the box takes, lit as a link is typed and read; Discover's popular while nothing is
 * typed, search results for words.
 */
@Composable
private fun ColumnScope.BoxField(a: Adding, text: TextFieldState, field: FocusRequester, nav: Nav, reading: Boolean, lit: Takes?, read: (String) -> Unit, close: () -> Unit) {
    val store = LocalStore.current; val type = LocalType.current; val tv = store.platform.isTv
    val t = text.text.toString().trim()
    val link = looksLikeLink(t)
    val goes = link || looksLikeCode(t)
    val accent = Ink.pandan
    // Up to the drawer's top edge, over its handle (phone) or the space above (beside the page), so the glow has no edge of its own.
    val density = androidx.compose.ui.platform.LocalDensity.current
    val above = with(density) { if (LocalWide.current) (store.platform.topBar + 20.dp).toPx() + WindowInsets.statusBars.union(WindowInsets.displayCutout).getTop(density) else (28.dp + 10.dp).toPx() }
    Column(Modifier.fillMaxWidth().drawBehind {
        val up = above
        drawRect(Brush.radialGradient(listOf(accent.copy(alpha = if (Ink.light) .16f else .30f), Color.Transparent), Offset(size.width / 2, 0f), size.height + up), Offset(0f, -up), androidx.compose.ui.geometry.Size(size.width, size.height + up))
    }
        .padding(horizontal = 24.dp).padding(top = if (tv) 0.dp else 4.dp, bottom = 4.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
        val badge = if (tv) 50.dp else 62.dp
        Box(Modifier.size(badge).background(Brush.linearGradient(listOf(lerp(accent, Color.White, .35f), accent)), RoundedCornerShape(badge * .32f)), Alignment.Center) { Icon(Icons.plus, badge * .46f, Ink.on) }
        Txt(tr("Add anything"), type.title.copy(textAlign = TextAlign.Center))
        Txt(tr("Lists, add-ons, plugins, playlists and sites. Paste one and Streamlah works out where it goes."), type.small.copy(textAlign = TextAlign.Center), maxLines = 3)
    }
    // The field, Paste and Add as one bar: Add round at its end, lit once there is a link or a code. Pressed, not passed
    // over by a remote's focus: OK in the field adds (a television has no Paste, nothing being copied there).
    Field(text, tr("Paste a link, or search"), Modifier.padding(horizontal = 20.dp).fillMaxWidth().focusRequester(field), ImeAction.Go, icon = Icons.search, onClear = { text.setTextAndPlaceCursorAtEnd("") }, end = {
        if (!tv && t.isEmpty()) Box(Modifier.focusProperties { canFocus = false }.pressable(18.dp) { store.platform.pasted()?.trim()?.let { p -> text.setTextAndPlaceCursorAtEnd(p); if (looksLikeLink(p) || looksLikeCode(p)) read(p) } ?: run { store.notice = tr("Nothing to paste") } }
            .background(Ink.line, RoundedCornerShape(18.dp)).height(38.dp).padding(horizontal = 14.dp), Alignment.Center) { Txt(tr("Paste"), type.small.copy(color = Ink.ivory, fontWeight = FontWeight.Bold)) }
        if (reading) Box(Modifier.size(42.dp), Alignment.Center) { Busy() }
        else Box(Modifier.focusProperties { canFocus = false }.pressable(21.dp) { if (goes) read(t) }.size(42.dp).background(if (goes) accent else Ink.line, CircleShape).semantics { contentDescription = tr("Add") }, Alignment.Center) {
            Icon(Icons.forward, 19.dp, if (goes) Ink.on else Ink.mute)
        }
    }) { if (goes) read(t) }
    when {
        t.isEmpty() -> Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), Arrangement.spacedBy(10.dp)) { Understands(null, false); OwnFilesCard(nav, close); Popular(nav, close) }
        link || reading -> Understands(lit ?: guessed(t), lit != null)
        else -> Results(t, a, nav, read, close)
    }
}

/** What the box takes, each with its app's mark: the one a link is lit (faintly, pulsing, while it is a guess; with a tick once read), the rest dimmed. */
@Composable
private fun Understands(on: Takes?, sure: Boolean) {
    val store = LocalStore.current; val type = LocalType.current
    val shown = Takes.entries.filter { k -> when (k.kind) {
        Kind.Manga, Kind.Aniyomi, Kind.Kotatsu -> store.platform.reads
        Kind.Aidoku -> store.platform.reads && store.platform.runsAidoku
        Kind.Websites -> store.websites.can
        else -> k != Takes.TvBox || store.websites.can
    } }
    val pulse = if (on != null && !sure && !store.light) rememberInfiniteTransition().animateFloat(.4f, 1f, infiniteRepeatable(tween(650), RepeatMode.Reverse)).value else 1f
    Column(Modifier.padding(horizontal = 24.dp).padding(top = 8.dp), Arrangement.spacedBy(10.dp)) {
        Txt(tr("Works with"), type.small.copy(fontWeight = FontWeight.Bold))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (k in shown) {
                val lit = k == on
                val (icon, hue) = k.kind?.mark ?: (Icons.tv to if (k == Takes.TvBox) Hue.teal else Hue.red)
                val shape = RoundedCornerShape(50)
                Row(Modifier.alpha(if (on != null && !lit) .38f else 1f).background(if (lit) hue.copy(alpha = .24f * pulse) else Ink.ivory.copy(alpha = .05f), shape)
                    .border(1.dp, if (lit) hue.copy(alpha = pulse) else Ink.ivory.copy(alpha = .08f), shape).height(30.dp).padding(start = 4.dp, end = 11.dp)
                    .semantics { if (lit) stateDescription = if (sure) "found" else "guessed" },
                    Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
                    Box(Modifier.size(22.dp).background(if (lit) hue else hue.copy(alpha = .2f), RoundedCornerShape(7.dp)), Alignment.Center) {
                        Icon(if (lit && sure) Icons.check else icon, 13.dp, if (lit) Color(0xFF0B0C0F) else hue)
                    }
                    Txt(k.label, type.small.copy(color = Ink.ivory, fontWeight = FontWeight.SemiBold, fontSize = 12.5.sp))
                }
            }
        }
    }
}

/** While nothing is typed: Discover's picks, each opening its page there, and Discover itself. */
@Composable
private fun Popular(nav: Nav, close: () -> Unit) {
    val store = LocalStore.current; val type = LocalType.current
    LaunchedEffect(Unit) { store.discovery.open() }
    val finding = remember { Finding() }
    val shown = discoverShown(finding).orEmpty()
    val rows = discoverRows(finding, shown).orEmpty()
    val picks = (rows.firstOrNull()?.offers ?: shown).filter { !store.discovery.installed(it) }.take(8)
    Row(Modifier.padding(start = 24.dp, end = 12.dp, top = 6.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Txt(tr("Popular in Discover"), type.small.copy(fontWeight = FontWeight.Bold), Modifier.weight(1f))
        Box(Modifier.pressable(12.dp) { close(); nav.push(Screen.Extensions()) }.padding(horizontal = 10.dp, vertical = 6.dp)) { Txt(tr("See all"), type.label.copy(color = Ink.pandan)) }
    }
    // None yet where Discover has no directory: where one goes, the box itself taking its code.
    if (picks.isEmpty() && store.prefs.directory.isBlank()) Txt(tr("Discover has no directory yet. Paste its code above."), type.small, Modifier.padding(horizontal = 24.dp), 2)
    // As rows: each with its list and language, and Install.
    val d = store.discovery
    Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 8.dp), Arrangement.spacedBy(8.dp)) {
        for (o in picks.take(if (store.platform.isTv) 3 else 5)) ResultRow(o.icon, o.name, listOfNotNull(o.listName, o.language?.let(::languageName)).joinToString("  ·  "), tr("Install"), d.busy(o), soft = true) { d.install(o) }
    }
}

/** Words typed: what is installed by that name, then Discover's; one word that may be a short code, offered as one too. */
@Composable
private fun ColumnScope.Results(q: String, a: Adding, nav: Nav, read: (String) -> Unit, close: () -> Unit) {
    val store = LocalStore.current; val type = LocalType.current; val d = store.discovery
    LaunchedEffect(Unit) { d.open() }
    // What is searched follows what is typed a moment after the typing stops: Discover's thousands scored at every letter
    // made the field lag behind the fingers.
    val finding = remember { Finding().apply { mine = false; text.setTextAndPlaceCursorAtEnd(q) } }
    LaunchedEffect(q) { if (finding.text.text.toString() != q) { delay(250); finding.text.setTextAndPlaceCursorAtEnd(q) } }
    val sought = finding.text.text.toString()
    val offers = discoverShown(finding).orEmpty()
    // Those of the category it was opened from first.
    val inDiscover = remember(offers, a.media) { offers.sortedBy { o -> if (a.media == null || o.purposes.any { it.name == a.media.name || a.media == Media.Films && it == Purpose.Films }) 0 else 1 }.take(30) }
    val mine = remember(sought, store.saved.installed, store.saved.addons, store.websites.all) {
        val l = sought.lowercase()
        store.saved.installed.filter { l in it.info.name.lowercase() }.take(8).map { i -> Triple(i.info.name, store.saved.repos.firstOrNull { it.url == i.repo }?.name ?: "", { nav.push(i.repo?.let { Screen.InList(it) } ?: Screen.Extensions(Kind.CloudStream)) }) } +
            store.saved.addons.filter { l in it.name.lowercase() }.take(4).map { x -> Triple(x.name, "Stremio", { nav.push(Screen.Extensions(Kind.Stremio)) }) } +
            store.websites.all.filter { l in it.shown.lowercase() }.take(4).map { w -> Triple(w.shown, if (w.site?.tvBox == true) tr("TVBox link") else tr("Website"), { nav.push(Screen.Extensions(Kind.Websites)) }) }
    }
    LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth(), contentPadding = PaddingValues(20.dp, 4.dp, 20.dp, 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (looksLikeCode(q)) item { Row(Modifier.fillMaxWidth().pressable(14.dp) { read(q) }.background(Ink.raised, RoundedCornerShape(14.dp)).padding(14.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Icon(Icons.plus, 18.dp, Ink.pandan); Txt(tr("Add “{1}” as a short code", q), type.label, Modifier.weight(1f), 2)
        } }
        if (mine.isNotEmpty()) { item { Txt(tr("Installed"), type.small.copy(fontWeight = FontWeight.Bold), Modifier.padding(top = 6.dp, start = 4.dp)) }
            items(mine) { (name, from, open) -> ResultRow(null, name, from, tr("Open"), false) { close(); open() } } }
        if (inDiscover.isNotEmpty()) { item { Txt(tr("In Discover"), type.small.copy(fontWeight = FontWeight.Bold), Modifier.padding(top = 6.dp, start = 4.dp)) }
            items(inDiscover, key = { it.key }) { o ->
                val had = d.installed(o)
                ResultRow(o.icon, o.name, listOfNotNull(o.listName, o.language?.let(::languageName)).joinToString("  ·  "), if (had) tr("Installed") else tr("Install"), d.busy(o), primary = !had) { if (had) { close(); nav.push(Screen.Offered(o.key)) } else d.install(o) }
            } }
        if (mine.isEmpty() && inDiscover.isEmpty() && !looksLikeCode(q)) item { Txt(if (d.offers.isEmpty()) tr("Reading the directory") else tr("Nothing matches."), type.body, Modifier.padding(4.dp)) }
    }
}

@Composable
private fun ResultRow(icon: String?, name: String, note: String, action: String, busy: Boolean, primary: Boolean = false, /** The accent's, faint. */ soft: Boolean = false, onClick: () -> Unit) {
    val type = LocalType.current
    Row(Modifier.fillMaxWidth().pressable(14.dp, onClick = onClick).background(Ink.raised, RoundedCornerShape(14.dp)).padding(horizontal = 12.dp, vertical = 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Logo(icon, name, 36.dp)
        Column(Modifier.weight(1f)) { Txt(name, type.label); if (note.isNotEmpty()) Txt(note, type.small, Modifier.padding(top = 2.dp)) }
        if (busy) Busy() else Box(Modifier.background(if (primary) Ink.pandan else if (soft) Ink.pandan.copy(alpha = .16f) else Ink.line, RoundedCornerShape(16.dp)).padding(horizontal = 12.dp, vertical = 6.dp)) { Txt(action, type.small.copy(color = if (primary) Ink.on else if (soft) Ink.pandan else Ink.ivory, fontWeight = FontWeight.Bold)) }
    }
}

/** A word on the card, in a colour where it says something. */
@Composable
private fun Badge(text: String, tone: Color? = null) {
    val type = LocalType.current
    Box(Modifier.background((tone ?: Ink.ivory).copy(alpha = if (tone == null) .08f else .16f), RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 3.dp)) {
        Txt(text, type.small.copy(color = tone ?: Ink.mute, fontSize = 11.sp, fontWeight = FontWeight.Bold))
    }
}
private val works get() = if (Ink.light) Color(0xFF1E8A5F) else Hue.green
private val warns get() = if (Ink.light) Color(0xFFA85F00) else Color(0xFFFFB14A)

/** What was found, said at the top of its card: its picture, name, where it is, and its words. */
@Composable
private fun Head(icon: String?, name: String, where: String, opened: Boolean, badges: @Composable () -> Unit) {
    val type = LocalType.current
    Column(Modifier.padding(horizontal = 24.dp), Arrangement.spacedBy(8.dp)) {
        if (opened) Txt(tr("Opened from a link"), type.small)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Logo(icon, name, 48.dp)
            Column(Modifier.weight(1f)) { Txt(name, type.title, maxLines = 2); Txt(where, type.small, Modifier.padding(top = 2.dp)) }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { badges() }
    }
}

/** A list: what it is, whether it runs here, its extensions to pick by language, and adding it with them or alone. */
@Composable
private fun ColumnScope.ListCard(f: LinkIs.OfList, a: Adding, nav: Nav, onInstalled: (List<String>) -> Unit, onClose: () -> Unit) {
    val store = LocalStore.current; val type = LocalType.current; val scope = rememberCoroutineScope()
    val r = f.repo
    val here = store.opensHere(f.kind)
    val have = remember(store.saved.installed, r) { store.installedOf(r).map { it.info.internalName }.toSet() }
    val offered = remember(r, store.adult) { store.offeredOf(r) }
    fun code(p: PluginInfo) = p.language?.split('-', '_')?.firstOrNull()?.lowercase()?.ifEmpty { null } ?: "other"
    val codes = remember(offered) { offered.groupingBy(::code).eachCount().entries.sortedByDescending { it.value }.map { it.key } }
    // The app's language first where the list has it, else the one it has most of; all where there is one.
    var language by remember { mutableStateOf(if (codes.size <= 1) null else codes.firstOrNull { it == appLanguage() } ?: codes.firstOrNull()) }
    val find = remember { TextFieldState() }
    val ticked = remember { mutableStateListOf<String>().apply { addAll(f.ticked - have) } }
    val q = find.text.toString().trim().lowercase()
    val shown = offered.filter { p -> (language == null || code(p) == language || p.internalName in f.ticked) && (q.isEmpty() || q in p.name.lowercase()) }
    fun can(p: PluginInfo) = !p.dart && p.status != 0 && p.internalName !in have
    var busy by remember { mutableStateOf(false) }
    val main = remember { FocusRequester() }
    if (store.platform.keys) LaunchedEffect(Unit) { main.take() }
    Head(r.iconUrl, r.name, hostIs(r.url), a.given != null) {
        Badge(tr("List for {1}", listWord(r, f.kind)), Ink.pandan)
        Badge(counted(r.plugins.size, "extension"))
        carries(r).forEach { Badge(tr(it)) }
        if (here) Badge("✓ " + tr("Works on this device"), works) else Badge(tr("Not on this device"), warns)
        if (f.had) Badge(tr("Added already"))
    }
    if (!here) {
        Txt(tr("Kept and synced: its extensions work on your other devices."), type.body, Modifier.padding(horizontal = 24.dp), 3)
        Button(tr("Add for my other devices"), Icons.plus, Look.Primary, Modifier.padding(horizontal = 20.dp).fillMaxWidth().focusRequester(main)) { store.keepRepo(r); store.notice = tr("{1} added", r.name); onClose() }
        return
    }
    Field(find, tr("Find an extension"), Modifier.padding(horizontal = 20.dp).fillMaxWidth(), icon = Icons.search) {}
    if (codes.size > 1) Margins(24.dp, 24.dp) { val drag = rememberLazyListState(); LazyRow(state = drag, modifier = Modifier.mouseDrags(drag).focusGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(horizontal = 20.dp, vertical = 2.dp)) {
        item { Chip(tr("All"), language == null, count = offered.size) { language = null } }
        items(codes) { c -> Chip(languageName(c), language == c, count = offered.count { code(it) == c }) { language = if (language == c) null else c } }
    } }
    val pickable = shown.filter(::can)
    Row(Modifier.padding(horizontal = 24.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Txt(language?.let(::languageName) ?: tr("All"), type.small.copy(fontWeight = FontWeight.Bold), Modifier.weight(1f))
        if (pickable.isNotEmpty()) {
            val all = pickable.all { it.internalName in ticked }
            Box(Modifier.pressable(12.dp) { if (all) ticked.removeAll(pickable.map { it.internalName }.toSet()) else pickable.forEach { if (it.internalName !in ticked) ticked += it.internalName } }.padding(horizontal = 8.dp, vertical = 6.dp)) {
                Txt(if (all) tr("Select none") else tr("Select all {1}", pickable.size), type.label.copy(color = Ink.pandan))
            }
        }
    }
    LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(horizontal = 20.dp, vertical = 2.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (shown.isEmpty()) item { Txt(tr("Nothing matches."), type.body, Modifier.padding(4.dp)) }
        items(shown, key = { it.internalName }) { p ->
            val on = p.internalName in ticked
            Row(Modifier.fillMaxWidth().pressable(14.dp) { if (can(p)) { if (on) ticked -= p.internalName else ticked += p.internalName } }.background(Ink.raised, RoundedCornerShape(14.dp)).padding(horizontal = 12.dp, vertical = 9.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Logo(p.iconUrl?.replace("%size%", "128"), p.name, 36.dp)
                Column(Modifier.weight(1f)) {
                    Txt(p.name, if (can(p) || p.internalName in have) type.label else type.label.copy(color = Ink.mute))
                    Txt(listOfNotNull(if (p.internalName in f.ticked) tr("Named in the link") else null, if (p.dart) tr("Can't run here") else if (p.status == 0) tr("Down") else null, if (p.forAdults) "NSFW" else null, p.language?.uppercase(), r.versionShown(p)).joinToString("  ·  "), type.small, Modifier.padding(top = 2.dp))
                }
                when {
                    p.internalName in have -> Txt(tr("Installed"), type.small.copy(color = works, fontWeight = FontWeight.Bold))
                    can(p) -> Box(Modifier.size(24.dp).then(if (on) Modifier.background(Ink.pandan, RoundedCornerShape(12.dp)) else Modifier.border(2.dp, Ink.line, RoundedCornerShape(12.dp))), Alignment.Center) { if (on) Icon(Icons.check, 15.dp, Ink.on) }
                }
            }
        }
    }
    val picked = offered.filter { it.internalName in ticked && can(it) }
    Column(Modifier.padding(horizontal = 20.dp), Arrangement.spacedBy(8.dp)) {
        if (busy) Row(Modifier.height(48.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { Busy(); Txt(store.doing ?: tr("Adding {1}", r.name), type.label, Modifier.weight(1f), 2) }
        else {
            Button(if (picked.isEmpty()) tr("Add the list") else tr("Add list and install {1}", picked.size), Icons.plus, Look.Primary, Modifier.fillMaxWidth().focusRequester(main)) {
                busy = true
                scope.launch {
                    try {
                        val repo = store.keepRepo(r)
                        if (picked.isEmpty()) { store.notice = tr("{1} added", repo.name); onClose(); nav.push(Screen.InList(repo.url)); return@launch }
                        val mine = picked.mapNotNull { p -> repo.plugins.firstOrNull { it.internalName == p.internalName } }
                        store.installAll(mine.map { repo to it })
                        store.doing = null
                        val got = mine.mapNotNull { store.installed(repo, it) }
                        store.notice = if (got.size == mine.size) tr("{1} added", counted(got.size, "extension")) else tr("{1} added, {2} could not be", counted(got.size, "extension"), mine.size - got.size)
                        // Opened from a category's Sources: they show there too.
                        a.media?.let { m -> for (i in got) for (s in store.homeSources.filter { s -> i.sources.any { it.id == s.id } }) if (m in s.mediaCan() && m !in store.prefs.mediaOf(s)) store.showIn(s, m, true) }
                        if (got.isEmpty()) onClose() else onInstalled(got.map { it.key })
                    } finally { busy = false }
                }
            }
            if (picked.isNotEmpty()) Button(tr("Only add the list"), modifier = Modifier.fillMaxWidth()) { val repo = store.keepRepo(r); store.notice = tr("{1} added", repo.name); onClose(); nav.push(Screen.InList(repo.url)) }
        }
    }
}

/** Anything but a list: an add-on, a Nuvio list, music sources, a playlist, a website, or nothing Streamlah can add. */
@Composable
private fun ColumnScope.OtherCard(f: LinkIs, a: Adding, nav: Nav, onLook: (String) -> Unit, onClose: () -> Unit) {
    val store = LocalStore.current; val type = LocalType.current; val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    val main = remember { FocusRequester() }
    if (store.platform.keys) LaunchedEffect(f) { main.take() }
    fun go(work: suspend () -> Unit) { if (!busy) { busy = true; scope.launch { try { work() } finally { busy = false } } } }
    @Composable fun Main(text: String, icon: androidx.compose.ui.graphics.vector.ImageVector? = Icons.plus, run: suspend () -> Unit) {
        if (busy) Row(Modifier.padding(horizontal = 20.dp).height(48.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { Busy() }
        else Button(text, icon, Look.Primary, Modifier.padding(horizontal = 20.dp).fillMaxWidth().focusRequester(main)) { go(run) }
    }
    @Composable fun Another() = Button(tr("Try another link"), null, Look.Primary, Modifier.padding(horizontal = 20.dp).fillMaxWidth().focusRequester(main)) { if (a.link != null || a.given != null) onClose() else nav.adding = a.copy(n = a.n + 1) }
    when (f) {
        is LinkIs.OfAddon -> {
            val x = f.addon
            Head(x.logo, x.name, hostIs(x.base), a.given != null) {
                Badge(tr("Stremio add-on"), Ink.pandan)
                if (x.version.isNotEmpty()) Badge("v" + x.version)
                if (x.catalogs.isNotEmpty()) Badge(counted(x.catalogs.size, "catalog"))
                if (f.had) Badge(tr("Added already"))
            }
            x.about?.let { Txt(it, type.small, Modifier.padding(horizontal = 24.dp), 3) }
            Main(if (f.had) tr("Refresh it") else tr("Install add-on")) {
                if (store.addAddon(x.base).await()) {
                    val base = x.base
                    val mine = store.homeSources.filter { it.addon == base }
                    a.media?.let { m -> mine.forEach { s -> if (m in s.mediaCan() && m !in store.prefs.mediaOf(s)) store.showIn(s, m, true) } }
                    onClose(); if (mine.isNotEmpty()) nav.adding = Adding(a.media, placing = listOf(ADDON_PLACE + base))
                }
            }
        }
        is LinkIs.OfNuvio -> {
            Head(null, f.list.name, hostIs(f.list.url), a.given != null) { Badge(tr("Nuvio list"), Ink.pandan); Badge(counted(f.list.scrapers.size, "scraper")); if (f.had) Badge(tr("Added already")) }
            Main(if (f.had) tr("Refresh it") else tr("Add the list")) { if (store.addNuvio(f.list.url).await()) { onClose(); nav.push(Screen.InNuvio(f.list.url)) } }
        }
        is LinkIs.OfMusic -> {
            Head(null, f.list.name, hostIs(f.list.url), a.given != null) { Badge(tr("Music sources"), Ink.pandan); Badge(counted(f.list.sources.size, "source")); if (f.had) Badge(tr("Added already")) }
            Txt(tr("Choose which of its sources to turn on in Music."), type.small, Modifier.padding(horizontal = 24.dp), 2)
            Main(tr("Add to Music")) { store.music.addList(f.list.url)?.let { store.notice = it } ?: run { onClose(); nav.push(Screen.Extensions(Kind.Music)) } }
        }
        is LinkIs.OfDirectory -> {
            Head(null, Directory.shown(f.url) ?: hostIs(f.url), hostIs(f.url), a.given != null) { Badge(tr("Directory"), Ink.pandan); Badge(counted(f.lists, "list")); if (f.inUse) Badge(tr("In use")) }
            Txt(tr("A directory names lists of extensions for Discover to show. Nothing is installed until you choose one there."), type.small, Modifier.padding(horizontal = 24.dp), 3)
            Main(if (f.inUse) tr("Open Discover") else tr("Use for Discover"), Icons.forward) {
                if (!f.inUse) { store.setPrefs { it.copy(directory = f.url) }; store.discovery.reset() }
                onClose(); nav.push(Screen.Extensions())
            }
        }
        is LinkIs.OfPlaylist -> {
            Head(null, nameOfAddress(f.url), hostIs(f.url), a.given != null) { Badge(tr("Live TV playlist"), Ink.pandan); if (f.had) Badge(tr("Added already")) }
            if (!f.had) Main(tr("Add to Live TV")) { val said = store.live.add(f.url); store.notice = said; if (store.saved.playlists.any { it.url == f.url }) onClose() }
        }
        is LinkIs.OfSite -> {
            Head(null, siteName(f.url), f.url, a.given != null) { Badge(tr("Website"), Ink.pandan); Badge(tr("Not a list or an add-on")); if (f.had) Badge(tr("Added already")) }
            Txt(tr("Streamlah can look for its search, rows, episodes and video. Where it finds them, the site is a source like any other; where not, it opens in the app's browser."), type.body, Modifier.padding(horizontal = 24.dp), 5)
            Main(if (f.had) tr("Look at it again") else tr("Look at this site"), Icons.globe) { onLook(f.url) }
        }
        is LinkIs.Unopened -> {
            val other = f.alike && store.opensHere(Kind.Kotatsu)
            Column(Modifier.padding(horizontal = 24.dp), Arrangement.spacedBy(8.dp)) {
                Txt(tr("Not supported yet"), type.title)
                for (s in KotatsuParts.unopenedWhy(other)) Txt(s, type.body, maxLines = 4)
            }
            if (other) Main(tr("Show Gekkoushi"), Icons.forward) { nav.adding = Adding(a.media, KotatsuParts.GEKKOUSHI) } else Another()
        }
        is LinkIs.Unknown -> {
            Column(Modifier.padding(horizontal = 24.dp), Arrangement.spacedBy(8.dp)) {
                Txt(tr("Nothing to add"), type.title)
                Txt(f.why, type.body, maxLines = 4)
            }
            Another()
        }
        else -> {}
    }
    if (!busy && f !is LinkIs.Unknown && !(f is LinkIs.Unopened && !(f.alike && store.opensHere(Kind.Kotatsu)))) Button(tr("Not now"), modifier = Modifier.padding(horizontal = 20.dp).fillMaxWidth()) { onClose() }
}

/** An add-on's sources, said in [Adding.placing] by its address after this. */
const val ADDON_PLACE = "addon:"

/**
 * Where what was just installed shows: each source with the categories it can be in, lit where it shows; a touch puts it in or
 * takes it out ([Prefs.showIn], synced as it was). Then done, or to the first category it shows in.
 */
@Composable
private fun ColumnScope.PlacesStep(keys: List<String>, opened: Media?, nav: Nav, onClose: () -> Unit) {
    val store = LocalStore.current; val type = LocalType.current
    val installs = keys.mapNotNull { k -> store.saved.installed.firstOrNull { it.key == k } }
    val addons = keys.filter { it.startsWith(ADDON_PLACE) }.map { it.removePrefix(ADDON_PLACE) }
    // Each with its sources as Home has them (kinds filled from the extension's where a source says none).
    val groups: List<Pair<String, List<Source>>> = installs.map { i -> i.info.name to store.homeSources.filter { s -> i.sources.any { it.id == s.id } } } +
        addons.map { b -> (store.saved.addons.firstOrNull { it.base == b }?.name ?: b) to store.homeSources.filter { it.addon == b } }
    val main = remember { FocusRequester() }
    if (store.platform.keys) LaunchedEffect(Unit) { main.take() }
    val from = installs.firstOrNull()?.repo?.let { u -> store.saved.repos.firstOrNull { it.url == u }?.name }
    Column(Modifier.padding(horizontal = 24.dp), Arrangement.spacedBy(4.dp)) {
        Txt(if (installs.size + addons.size == 1) groups.first().first else if (from != null) tr("{1} from {2}", counted(installs.size, "extension"), from) else counted(installs.size + addons.size, "extension"), type.title, maxLines = 2)
        Txt(tr("Here's where they show. Touch one to change it."), type.small, maxLines = 2)
    }
    LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth(), contentPadding = PaddingValues(horizontal = 20.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((name, sources) in groups) {
            item(key = "n$name") {
                Column(Modifier.fillMaxWidth().background(Ink.raised, RoundedCornerShape(14.dp)).padding(12.dp), Arrangement.spacedBy(8.dp)) {
                    Txt(name, type.label)
                    if (sources.isEmpty()) Txt(tr("It has nothing to show on Home: it finds streams for what you open"), type.small, maxLines = 2)
                    for (s in sources) {
                        if (sources.size > 1) Txt(s.name, type.small)
                        val now = store.prefs.mediaOf(s)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            for (m in s.mediaCan().sortedBy { it.ordinal }) {
                                val on = m in now
                                Row(Modifier.pressable(16.dp) { store.showIn(s, m, !on) }.background(if (on) m.color else Ink.line, RoundedCornerShape(16.dp)).padding(horizontal = 12.dp, vertical = 7.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                                    Icon(if (on) Icons.check else Icons.plus, 14.dp, if (on) Color.Black else Ink.mute)
                                    Txt(m.label, type.small.copy(color = if (on) Color.Black else Ink.ivory, fontWeight = FontWeight.Bold))
                                }
                            }
                        }
                        if (now.isEmpty()) Txt(tr("Hidden everywhere"), type.small.copy(color = warns))
                    }
                }
            }
        }
    }
    val first = groups.flatMap { it.second }.firstNotNullOfOrNull { s -> store.prefs.mediaOf(s).let { now -> opened?.takeIf { it in now } ?: now.minByOrNull { it.ordinal } } }
    Column(Modifier.padding(horizontal = 20.dp), Arrangement.spacedBy(8.dp)) {
        Button(tr("Done"), null, Look.Primary, Modifier.fillMaxWidth().focusRequester(main)) { onClose() }
        // There with what was just installed open, not the source that was open before it: the first of them that shows there.
        val opening = first?.let { m -> groups.flatMap { it.second }.firstOrNull { m in store.prefs.mediaOf(it) } }
        if (first != null && store.prefs.categories) Button(tr("Go to {1}", first.label), modifier = Modifier.fillMaxWidth()) {
            onClose(); nav.goTo(store, first, null)
            opening?.let(store::choose)
        }
    }
}

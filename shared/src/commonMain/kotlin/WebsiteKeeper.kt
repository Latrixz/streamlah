package com.streamlah

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.encodeToString
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * The person's websites (Extensions › Websites): added by their address and looked at ([lookAtSite]), each kept as one of
 * their servers ([ServerKind.Website]), so it syncs and is backed up as those are. What catches a video on a page is here
 * too, for websites' titles and for any source that found none ([onPage]).
 */
class WebsiteKeeper(private val store: Store) {
    private val platform get() = store.platform
    val all: List<MediaServer> get() = store.servers.filter { it.kind.web }
    /** A website being looked at, as it is added: its address, and how each step stands. */
    class Looking(val address: String, id: String) {
        /** What it is kept as: one added already, or its own. Known for good once it is seen what is at its address ([idFor]). */
        var id by mutableStateOf(id)
        val steps = mutableStateMapOf<SiteStep, StepSaid>().apply { SiteStep.entries.forEach { put(it, StepSaid(StepState.Waiting)) } }
        var map by mutableStateOf<SiteMap?>(null)
        /** It says it is a site of comics, found as it is looked at: its steps are its chapters and their pages from then on. */
        var comics by mutableStateOf(false)
        /** A TVBox link: said so from the start, or once it is found to be one. */
        var box by mutableStateOf(false)
        /** The name it is added under: the person's, else the site's own ([siteName]). Kept as it was for one added already. */
        val name = androidx.compose.foundation.text.input.TextFieldState(siteName(address))
        var job: Job? = null
        /** The person signed in to it as it was looked at: kept as its secret once it is added (where its titles showed then). */
        var signIn: SiteSignIn? = null
    }
    var looking by mutableStateOf<Looking?>(null)
        private set
    /** Websites can be read here: the device takes HTML apart. */
    val can get() = platform.dom != null

    /** The websites signed in to, by id ([SiteSignIn], each one's secret). */
    val signedIn = mutableStateMapOf<String, Boolean>()

    init {
        store.library.website = { s -> if (s.site?.api == TrpcSite.API) TrpcShelf(platform, s) { url -> streamsOn(url) }.also { ahead() } else if (s.site?.api == AtsuSite.API) AtsuShelf(platform, s)
            else if (s.site?.api == AnimeZoneSite.API) AnimeZoneShelf(platform, s, ::playersOn).also { ahead() }
            else if (s.site?.tvBox == true) TvBoxShelf(platform, s) else platform.dom?.let { dom -> WebsiteShelf(platform, s, dom) { url -> streamsOn(url) }.also { ahead() } } }
        store.library.kept = { s -> if (s.kind.web) store.scope.launch { took(s) } }
        store.scope.launch { loadSignIns() }
    }

    private var gotAhead = false
    /**
     * What a website's first video would wait for, made ready as one of them is first opened (its rows, a search, a title), not
     * once Play is pressed: the filter lists read, and on a computer the browser and the extensions' engine started. On Windows
     * they came to 10 s and more, one after another, for the first video after the app was opened. Not where memory is short.
     */
    internal fun ahead() {
        if (gotAhead || platform.lowMemory) return
        gotAhead = true
        // The page being opened comes first.
        store.scope.launch { delay(AHEAD_MS); launch { runCatching { platform.siteAhead() } }; runCatching { FilterLists.ready(platform, store.scope) } }
    }

    /** The sign-ins kept with the websites (here, from another device, or a backup), taken up: their pages are asked for with them. */
    suspend fun loadSignIns() {
        val all = all.associateWith { SiteSignIn.of(store.library.secretOf(it)) }
        SiteSignIns.keep(all.mapNotNull { (s, i) -> i?.let { s.address to it } }.toMap())
        val now = all.filterValues { it != null }.keys.map { it.id }.toSet()
        signedIn.keys.retainAll(now); now.forEach { signedIn[it] = true }
    }

    /** [s]'s sign-in changed (here, or it came): taken up, or forgotten. Its secret is kept before it is among the websites. */
    private suspend fun took(s: MediaServer) {
        val i = SiteSignIn.of(store.library.secretOf(s))
        SiteSignIns.keepOne(s.address, i)
        if (i != null) signedIn[s.id] = true else signedIn.remove(s.id)
    }

    /**
     * [address]'s site shown to the person at [door] (its sign-in page) until they close it: what it gave the browser then, with
     * the browser's name. Null where nothing was given, or no browser can be shown here.
     */
    private suspend fun signInAt(address: String, door: String?): SiteSignIn? {
        val got = platform.visit(door ?: address, null) ?: run { store.notice = tr("This device has no browser to sign in with"); return null }
        // Its own pages' cookies too, where it signs in on another of its addresses.
        val page = platform.hiddenPage("")
        val (more, agent) = try { (runCatching { page?.cookies(address) }.getOrNull().orEmpty()) to runCatching { page?.agent() }.getOrNull() } finally { runCatching { page?.close() } }
        val cookies = got + more
        if (cookies.isEmpty()) { store.notice = tr("Nothing was signed in to"); return null }
        return SiteSignIn(cookies, agent?.takeIf { it.isNotBlank() })
    }
    /** The person signs in to the website being looked at; it is looked at again then, signed in. */
    fun signIn(l: Looking) {
        store.scope.launch {
            val s = signInAt(l.address, l.map?.signIn) ?: return@launch
            SiteSignIns.signedIn(l.address, s)
            look(l.address, s)
        }
    }
    /** The person signs in to [w] again (its sign-in ran out, or it was never); it is looked at again then, and kept with Update. */
    fun signIn(w: MediaServer) {
        store.scope.launch {
            val s = signInAt(w.address, w.site?.signIn) ?: return@launch
            SiteSignIns.signedIn(w.address, s)
            look(w.address, s)
        }
    }
    /** [w] signed out of, on every device: its sign-in forgotten, and the browser's cookies of it here. */
    fun signOut(w: MediaServer) {
        store.scope.launch {
            SiteSignIns.forget(w.address)
            siteOf(w.address)?.let { SitePasses.drop(it) }
            store.library.keepSecret(w, null)
            runCatching { platform.forgetSite(w.address) }
            signedIn.remove(w.id)
            store.notice = tr("Signed out of {1}", w.shown)
        }
    }

    /** Looks at [input]'s site, the steps shown as they go; kept only when [keep] is called. A website already added is looked at again. */
    fun look(input: String, signIn: SiteSignIn? = null, box: Boolean = false): String? {
        val address = websiteAddress(input) ?: return tr("That isn't a website's address")
        if (platform.dom == null) return tr("Websites can't be read on this device")
        looking?.job?.cancel()
        val l = Looking(address, idFor(address, true.takeIf { box })).also { it.signIn = signIn }
        fun boxed() { l.box = true; l.id = idFor(address, true); if (l.name.text.toString() == siteName(address)) l.name.setTextAndPlaceCursorAtEnd(TvBox.nameFor(address)) }
        if (box) boxed()
        looking = l
        l.job = store.scope.launch {
            // One added already keeps the kind it was given ([SiteReader.keptKind]).
            try { l.map = lookAtSite(platform, platform.dom!!, address, ::catchOn, { l.comics = true }) { step, said -> l.steps[step] = said }.let { m -> 
                if (m.tvBox && !l.box) boxed()
                // Nor one whose kind its API says: AnimeZone, kept as a site of comics before (issue 74).
                if (m.tvBox || m.api == AnimeZoneSite.API) m else m.copy(kind = SiteReader.keptKind(m.kind, all.firstOrNull { it.id == l.id }?.site?.kind)) } }
            catch (e: CancellationException) { throw e } catch (x: Throwable) { l.map = SiteMap(); l.steps[SiteStep.Opens] = StepSaid(StepState.None, x::class.simpleName ?: "Error") }
            // Not inside a private space: the file isn't sealed, and would say which site was looked at.
            if (store.space == null) l.map?.let { saveDiagnostic(l, it) }
        }
        return null
    }
    /** The website being looked at was added already: it is updated, not added. */
    fun updating(l: Looking) = all.any { it.id == l.id }
    fun stopLooking() {
        val signed = looking?.signIn != null
        looking?.job?.cancel(); looking = null
        // A sign-in made as it was looked at and not kept: the one kept (if any) again.
        if (signed) store.scope.launch { loadSignIns() }
    }

    /** The website looked at, kept: a source where its titles were found ([asSource]), else one to open. */
    suspend fun keep(asSource: Boolean) {
        val l = looking ?: return
        val map = (l.map ?: SiteMap()).let { if (asSource) it else it.copy(works = false) }
        val had = all.firstOrNull { it.id == l.id }
        // Its name is what its titles are kept under: one added already keeps it.
        val wanted = l.name.text.toString().trim().take(40).ifBlank { nameOf(l.address, map) }
        val name = had?.name ?: uniqueName(wanted)
        val kept = MediaServer(l.id, ServerKind.Website, name, l.address, site = map.copy(popups = had?.site?.popups == true), label = if (had != null) had.label else shownAs(wanted, name))
        // Its sign-in kept with it: the one made as it was looked at, where its titles showed with it; else the one it had.
        store.keepServer(kept, l.signIn?.takeIf { map.signIn == null }?.text() ?: store.library.secretOf(kept))
        if (l.signIn != null) loadSignIns()
        looking = null
        store.notice = if (had != null) tr("{1} updated", kept.shown) else tr("{1} added", kept.shown)
        if (map.works) store.showHome()
    }

    /** A website is one for its host; a TVBox link is its whole address, as one host (GitHub's) holds many. */
    private fun at(address: String, box: Boolean?) = all.firstOrNull { w -> if (w.site?.tvBox == true) box != false && TvBox.sameLink(w.address, address) else box != true && hostIn(w.address) == hostIn(address) }
    /** One another profile has among its own is another, with a sign-in and a name of its own ([MediaServer.whose]). */
    private fun newId(address: String) = ("site-" + md5(address).take(12)).let { id -> if (hidden(id)) "site-" + md5(address + "|" + store.saved.kitId()).take(12) else id }
    private fun hidden(id: String) = all.none { it.id == id } && store.saved.servers.any { it.id == id }
    /** The name it shows, where [name] had a number put after [wanted] only for another profile's sake. */
    private fun shownAs(wanted: String, name: String) = wanted.takeIf { it != name && store.sources.none { s -> s.name == it } && all.none { s -> s.name == it || s.shown == it } }
    private fun idFor(address: String, box: Boolean? = null) = at(address, box)?.id ?: newId(address)
    /** What a website is called until the person names it. */
    fun nameOf(address: String, map: SiteMap?) = if (map?.tvBox == true) TvBox.nameFor(address) else siteName(address)
    /** Whether one of the person's websites is at [address]'s site; for a TVBox link ([box]), that very link. */
    fun has(address: String, box: Boolean? = null) = websiteAddress(address)?.let { a -> at(a, box) != null } == true
    /**
     * A website from a shared set, kept with what was found of it there ([SiteMap.taken]), so it isn't looked at again; one with
     * no map is kept to be opened, and can be looked at from Extensions › Websites. False where it isn't an address or is here.
     */
    suspend fun take(item: PackItem): Boolean {
        val address = websiteAddress(item.url) ?: return false
        if (has(address, item.site?.tvBox ?: false)) return false
        val wanted = item.name.trim().take(40).ifBlank { nameOf(address, item.site) }
        val name = uniqueName(wanted)
        store.keepServer(MediaServer(newId(address), ServerKind.Website, name, address, site = item.site?.taken() ?: SiteMap(), label = shownAs(wanted, name)), null)
        return true
    }

    /** [s] called [name] from now on: its titles stay its own (they are kept under the name it was added with). */
    suspend fun rename(s: MediaServer, name: String) {
        val n = name.trim().take(40)
        if (n.isEmpty()) return
        store.keepServer(s.copy(label = n.takeIf { it != s.name }), store.library.secretOf(s))
    }

    /** A name no other source has: the site's, with a number after it where one does. */
    private fun uniqueName(host: String): String {
        val taken = store.sources.map { it.name }.toSet() + store.saved.servers.flatMap { listOf(it.name, it.shown) }
        if (host !in taken) return host
        return (2..99).map { "$host $it" }.first { it !in taken }
    }

    fun remove(s: MediaServer) { store.removeServer(s) }

    /** Saves a sanitized report through the device's own file picker. Nothing is uploaded by StreamLah. */
    fun report(s: MediaServer) = saveReport(s.address) { platform.read(diagnosticFile(s.id)) ?: diagnostic(s.address, s.site ?: SiteMap(), emptyMap()) }
    /** The site being looked at, as each step went: where it failed is where a report is wanted most. */
    fun report(l: Looking) = saveReport(l.address) { diagnostic(l.address, l.map ?: SiteMap(), stagesOf(l)) }
    /** Sends [s]'s report to StreamLah's Discord (#bug-reports, through StreamLah Assistant), asked first: only when the person says so. */
    fun send(s: MediaServer) = sendReport { platform.read(diagnosticFile(s.id)) ?: diagnostic(s.address, s.site ?: SiteMap(), emptyMap()) }
    fun send(l: Looking) = sendReport { diagnostic(l.address, l.map ?: SiteMap(), stagesOf(l)) }
    private fun sendReport(made: suspend () -> String) {
        store.scope.launch { store.notice = sendReport(platform, made()) }
    }
    private fun saveReport(address: String, made: suspend () -> String) {
        store.scope.launch {
            val text = made()
            val asked = platform.saveFile("Streamlah-website-report-${siteName(address)}-${platform.todayAt()}.json", text) {
                store.notice = tr("Diagnostic report saved. Attach it to a GitHub issue or Discord message")
            }
            if (!asked) store.notice = tr("This device has nothing to choose a file with")
        }
    }

    private fun diagnosticFile(id: String) = "website-diagnostic-${id.filter { it.isLetterOrDigit() || it == '-' }.take(80)}.json"
    private fun stagesOf(l: Looking) = l.steps.mapKeys { it.key.word }.mapValues { (_, s) -> s.state.name + (s.note?.let { ": $it" } ?: "") }
    private suspend fun saveDiagnostic(l: Looking, map: SiteMap) {
        runCatching { platform.write(diagnosticFile(l.id), diagnostic(l.address, map, stagesOf(l))) }
    }
    private suspend fun diagnostic(address: String, map: SiteMap, stages: Map<String, String>): String {
        val page = runCatching { readPage(platform, address, map.rendered) }.getOrNull()
        val fingerprint = page?.let { runCatching { SiteReader.fingerprint(platform.dom!!, it, address) }.getOrNull() }
        val result = linkedMapOf(
            "source" to map.works.toString(), "rendered" to map.rendered.toString(), "search" to (map.search != null).toString(),
            "rows" to map.rows.size.toString(), "episodes" to map.episodes.toString(), "kind" to (map.kind ?: "mixed or unknown"), "wall" to map.walled.toString(), "signIn" to (map.signIn != null).toString(),
        )
        // Every field written, its format too (the Assistant reads it), even where it is as it always is.
        return Json { prettyPrint = true; encodeDefaults = true }.encodeToString(SiteDiagnostic(site = safeDiagnosticUrl(address), madeAt = platform.todayAt(), appVersion = platform.version, stages = stages, result = result, fingerprint = fingerprint))
    }
    /** Its pop-ups are let through, or blocked again (the shield's Allow this site's pop-ups). */
    suspend fun popups(s: MediaServer, on: Boolean) { store.keepServer(s.copy(site = (s.site ?: SiteMap()).copy(popups = on)), store.library.secretOf(s)) }
    fun of(url: String) = all.firstOrNull { it.site?.tvBox != true && siteOf(it.address) == siteOf(url) }

    /** One page looked in at a time (two where there is memory for it): each is a whole browser's work. */
    private val room = Semaphore(if (platform.lowMemory) 1 else 2)
    /** What was caught on pages lately, by the page: played again at once (the person's own press caught it, in [SiteBrowser]). */
    private val caught = HashMap<String, Pair<Long, List<Caught>>>()
    /** By site: how many of its pages running gave no video, and when the last did ([streamsOn]). */
    private val dry = HashMap<String, Pair<Int, Long>>()
    private val DRY_MS = 30 * 60_000L

    fun remember(page: String, videos: List<Caught>) { if (videos.isNotEmpty()) caught[page] = platform.now() to videos }

    /** The videos [url]'s page plays, caught out of sight; none where it has none, or there is no browser here. */
    suspend fun catchOn(url: String, referer: String? = null, limitMs: Long = 30_000): List<Caught> {
        caught[url]?.takeIf { platform.now() - it.first < 10 * 60_000 }?.let { return it.second }
        val popups = of(url)?.site?.popups == true
        return room.withPermit {
            SiteSignIns.ready(platform, url)
            val lists = FilterLists.forVideos(platform, store.scope, url, referer)
            val page = platform.hiddenPage(AdShield.script("", popups) + playScript(""), lists) ?: return@withPermit emptyList()
            try { catchVideos(page, url, platform::now, limitMs, referer, lists) } finally { runCatching { page.close() } }
        }.let { playable(it) }.also { remember(url, it) }
    }

    /**
     * Of what was caught, not an HLS list that isn't one (a player's list of its ads, at an address ending .m3u8), one that isn't
     * there, nor the parts of a master list also caught ([withoutMastersParts]).
     */
    private suspend fun playable(caught: List<Caught>): List<Caught> = coroutineScope {
        val read = caught.map { c ->
            async {
                if (!c.url.substringBefore('?').endsWith(".m3u8", true)) return@async c to null
                val head = runCatching { withTimeout(8_000) { platform.send(c.url, c.headers, null, "GET") } }.getOrNull() ?: return@async c to null
                // Not there (404, 410: q.vidgold.vip's, asked for by cinezo's player and passed over): no stream at all.
                if (head.code == 404 || head.code == 410) return@async null
                (c to head.text.takeIf { head.ok }).takeIf { !head.ok || head.text.trimStart().startsWith("#EXTM3U") }
            }
        }.awaitAll().filterNotNull()
        withoutMastersParts(read)
    }

    /** A website's episode's streams: what its page plays. */
    suspend fun streamsOn(url: String): Streams {
        // Each of the page's players (its servers): read by CloudStream's extractors, else the video its page names (OK.ru's),
        // else caught on its own page (as the site's page has it, without the site's ads). All of them, to choose between:
        // Dailymotion's last, as its first list is read in a page out of sight first ([Dailymotion]). (The site's page itself would only play
        // the same players again, with its ads: caught only where it names none.)
        val page = runCatching { readPage(platform, url, false) }.getOrNull()
        // MacCMS direct lines expose the final media URL in player_aaaa. Read it exactly as the site's player does,
        // before opening a browser or third-party parser.
        page?.let { SiteReader.macCmsVideo(it) }?.let { video ->
            val headers = mapOf("Referer" to url, "User-Agent" to SCRIPT_AGENT) + SiteSignIns.cookie(url)
            return Streams(listOf(Stream(tr("Caught on {1}", hostIn(url) ?: url), video, qualityOfAddress(video), streamKindOf(video), headers, false, from = PAGE_FROM)), emptyList())
        }
        // The page's own player names its video (wowxxx.to's 2160p, 720p, 480p): those, not what plays first (its ad).
        page?.let { SiteReader.ownVideos(platform.dom!!, it, url) }?.takeIf { it.isNotEmpty() }?.let { own ->
            val headers = mapOf("Referer" to url, "User-Agent" to SCRIPT_AGENT) + SiteSignIns.cookie(url)
            // Where each leads, asked here as the page was: a tube site's file (KVS's get_file) is let to the address that read the
            // page only (its IPv6 or its IPv4), and the player may go by the other; the server it leads to lets either.
            val led = coroutineScope { own.map { (video, _) -> async { runCatching { withTimeout(10_000) { platform.send(video, headers, null, "HEAD") } }.getOrNull()?.takeIf { it.ok }?.at?.takeIf { it.startsWith("http") } ?: video } }.awaitAll() }
            return Streams(own.mapIndexed { i, (_, q) -> val video = led[i]
                Stream(if (own.size > 1) tr("Caught on {1}, {2}", hostIn(url) ?: url, i + 1) else tr("Caught on {1}", hostIn(url) ?: url), video, q, streamKindOf(video), headers, false, from = PAGE_FROM) }, emptyList())
        }
        // Its download page's mirrors that lead to the file (microtv.cv's): played as they are, before a player that may let nothing out.
        page?.let { downloadVideos(platform, platform.dom!!, it, url) }?.takeIf { it.isNotEmpty() }?.let { return Streams(it, emptyList()) }
        // Its players, or those its server buttons post for (m4uhdfree's): not what its page out of sight plays first, its ad.
        // An episode that is a posting button's: its page's own player is another episode's.
        // A quality menu's players (animepahe's 360p, 720p, 1080p, in Japanese and English): in the person's sound, best first.
        val choices = page?.takeIf { SiteReader.POSTED !in url }?.let { runCatching { SiteReader.playerChoices(platform.dom!!, it, url) }.getOrNull() }.orEmpty()
        val players = if (SiteReader.POSTED in url) page?.let { postedPlayers(url, it) }.orEmpty()
            else page?.let { SiteReader.byChoice(SiteReader.embedsOf(platform.dom!!, it, url, all = true), choices, soundLanguages(store.prefs)).take(8) }.orEmpty().ifEmpty { page?.let { postedPlayers(url, it) }.orEmpty() }
        // Their sound named where the menu has more than one.
        val sounds = players.mapNotNull { choices[it]?.audio }.distinct().size > 1
        val host = hostIn(url) ?: url
        if (players.isEmpty()) {
            // Its page out of sight would play the episode it opens on, not this one.
            if (SiteReader.POSTED in url) throw ServerError(tr("No video was caught on its page"))
            // A page that only leads to its player's (animezid.org's /watch.php to /play.php): that page's.
            page?.let { SiteReader.playPage(platform.dom!!, it, url) }?.let { return streamsOn(it) }
            // A person's or a list's page has no video of its own: what its page would play out of sight is its ads.
            if (page != null && SiteReader.listedTitles(platform.dom!!, page, url).isNotEmpty()) throw ServerError(tr("No video was caught on its page"))
            // A site whose pages gave no video twice running (its videos sealed, as vegaplay's): the person's other sources are
            // asked at once, not after half a minute of its page out of sight; its page is tried again after a while.
            dry[host]?.let { (n, at) -> if (n >= 2 && platform.now() - at < DRY_MS) throw ServerError(tr("No video was caught on its page")) }
            val got = caughtStreams(catchOn(url))
            if (got.links.isEmpty()) { dry[host] = ((dry[host]?.first ?: 0) + 1) to platform.now(); throw ServerError(tr("No video was caught on its page")) }
            dry.remove(host)
            return got
        }
        return played(players, url, choices, sounds)
    }

    /** What an episode's [players] play, named by its site's API and not its [page] (AnimeZone's): in the person's sound, best first. */
    suspend fun playersOn(players: List<String>, page: String, choices: Map<String, SiteReader.PlayerChoice>): Streams {
        val first = SiteReader.byChoice(players, choices, soundLanguages(store.prefs)).take(8)
        return played(first, page, choices, first.mapNotNull { choices[it]?.audio }.distinct().size > 1)
    }

    private suspend fun played(players: List<String>, url: String, choices: Map<String, SiteReader.PlayerChoice>, sounds: Boolean): Streams {
        val found = coroutineScope { players.map { p -> async { runCatching { withTimeout(40_000) { fromPlayer(p, url) } }.getOrNull()?.let { chosen(it, p, choices[p], sounds) } } }.awaitAll() }.filterNotNull()
        val links = found.flatMap { it.links }.distinctBy { it.url }.sortedBy { l -> if ((hostIn(l.url) ?: "").contains("dailymotion")) 1 else 0 }
        if (links.isEmpty()) throw ServerError(tr("No video was caught on its page"))
        dry.remove(hostIn(url) ?: url)
        return Streams(links, found.flatMap { it.subtitles }.distinctBy { it.url })
    }

    /**
     * What a player of a quality menu gave ([SiteReader.playerChoices]): a stream that doesn't say its quality (Kwik's uwu.m3u8)
     * has its button's, and one caught on the page is named by its sound where the menu has more than one.
     */
    private fun chosen(got: Streams, player: String, choice: SiteReader.PlayerChoice?, sounds: Boolean): Streams {
        if (choice == null) return got
        val host = hostIn(player) ?: player
        return got.copy(links = got.links.map { l ->
            val named = if (sounds && choice.audio != null && l.from == PAGE_FROM) tr("Caught on {1}, {2}", host, tr(choice.audio)) else l.name
            l.copy(quality = if (l.quality > 0) l.quality else choice.quality, name = named)
        })
    }

    /**
     * The players of [url]'s server buttons, as its own script posts for them ([SiteReader.serverPosts]; m4uhdfree's): its page
     * loaded out of sight, so its post's token and the cookie it goes with are one session's, and each button's post made with
     * them, in its buttons' order. An episode's ([SiteReader.POSTED] after the page): its button's post first, then the server
     * buttons its answer has. None where [plain] (its page as read) has no such buttons.
     */
    private suspend fun postedPlayers(url: String, plain: String): List<String> {
        val dom = platform.dom ?: return emptyList()
        val address = url.substringBefore('#')
        val episode = url.substringAfter(SiteReader.POSTED, "").takeIf { it.isNotEmpty() }?.let { runCatching { decodeAddress(it) }.getOrDefault(it) }
        if (SiteReader.serverPosts(dom, plain, address).isEmpty()) return emptyList()
        val page = platform.hiddenPage("") ?: return emptyList()
        try {
            page.load(address, emptyMap())
            val html = withTimeoutOrNull(20_000) {
                var got: String? = null
                while (got == null) {
                    delay(400)
                    got = runCatching { page.eval("document.readyState != 'loading' && document.documentElement ? document.documentElement.outerHTML : ''") }.getOrNull()
                        ?.let { runCatching { Json.parseToJsonElement(it).jsonPrimitive.contentOrNull }.getOrNull() ?: it }
                        ?.takeIf { SiteReader.serverPosts(dom, it, address).isNotEmpty() }
                }
                got
            } ?: return emptyList()
            val cookie = runCatching { page.cookies(address) }.getOrNull().orEmpty().entries.joinToString("; ") { "${it.key}=${it.value}" }
            val agent = runCatching { page.agent() }.getOrNull()?.takeIf { it.isNotBlank() } ?: SCRIPT_AGENT
            val origin = Regex("^https?://[^/?#]+").find(address)?.value.orEmpty()
            val headers = mapOf("Content-Type" to "application/x-www-form-urlencoded; charset=UTF-8", "X-Requested-With" to "XMLHttpRequest", "Referer" to address, "Origin" to origin, "User-Agent" to agent) +
                (if (cookie.isNotEmpty()) mapOf("Cookie" to cookie) else emptyMap())
            suspend fun post(p: SiteReader.Posted) = runCatching { withTimeout(15_000) { platform.send(p.to, headers, p.fields.entries.joinToString("&") { "${encodePart(it.key)}=${encodePart(it.value)}" }, "POST") } }.getOrNull()?.takeIf { it.ok }?.text
            suspend fun players(posts: List<SiteReader.Posted>) = coroutineScope { posts.filter { !it.episode }.take(8).map { async { post(it) } }.awaitAll() }.filterNotNull().flatMap { SiteReader.embedsOf(dom, it, address) }
            val posts = SiteReader.serverPosts(dom, html, address)
            if (episode == null) return players(posts).distinct()
            // The episode's own answer: its player there, or its server buttons'.
            val answer = posts.firstOrNull { it.episode && it.value == episode }?.let { post(it) } ?: return emptyList()
            return (SiteReader.embedsOf(dom, answer, address) + players(SiteReader.serverPosts(dom, answer, address))).distinct()
        } catch (e: CancellationException) { throw e } catch (_: Throwable) { return emptyList() } finally { runCatching { page.close() } }
    }

    /**
     * What one player in [page] plays: as CloudStream's extractors read it, else as its page names it, else caught on it. The
     * extractors are asked first; an engine that is busy (hundreds of extensions starting) or slow to start doesn't hold the
     * video up: its page is looked at beside them after [EXTRACTORS_FIRST], and the first of the two to have a video is it.
     */
    private suspend fun fromPlayer(p: String, page: String): Streams {
        // Dailymotion's, read as its own player reads it (CloudStream's extractor doesn't know its players of today).
        Dailymotion.idOf(p)?.let { id -> runCatching { withTimeout(30_000) { Dailymotion.streams(platform, id) } }.getOrNull()?.takeIf { it.links.isNotEmpty() }?.let { return it } }
        // Google Drive's page plays its file a piece at a time by its scripts: the file itself.
        TrpcSite.fileOf(p).takeIf { it != p }?.let { file -> return Streams(listOf(Stream(tr("Caught on {1}", hostIn(p) ?: p), file, 0, streamKindOf(file), emptyMap(), false, from = PAGE_FROM)), emptyList()) }
        val host = hostIn(p) ?: p
        // A player no extractor knows, whose own page gave its video (cinezo.st's player.cinezo.live): not asked of them again, 1.5 to 3 s each time.
        val skip = host in ownPlayers
        // The extractors answered, and have none for it: not where they were only too slow to say.
        var none = false
        suspend fun extracted() = runCatching { withTimeout(20_000) { store.extract(p, page) } }.getOrNull()?.also { none = it.links.isEmpty() }?.takeIf { it.links.isNotEmpty() }?.let { Dailymotion.opened(platform, it) }
        if (skip) {
            val got = onItsPage(p, page, host)
            if (got.links.isNotEmpty()) return got
            // Its page gave nothing this time: the extractors are asked after all.
            ownPlayers -= host
            return extracted() ?: got
        }
        var onPage = false
        val got = firstWithVideo(if (platform.lowMemory) EXTRACTORS_FIRST_SMALL else EXTRACTORS_FIRST, ::extracted) { onItsPage(p, page, host).takeIf { it.links.isNotEmpty() }?.also { onPage = true } }
        if (got != null && onPage && none) ownPlayers += host
        return got ?: Streams(emptyList(), emptyList())
    }
    /** The videos the player [p]'s own page names, else those caught on it out of sight. */
    private suspend fun onItsPage(p: String, page: String, host: String): Streams {
        val named = runCatching { platform.send(p, mapOf("User-Agent" to SCRIPT_AGENT, "Referer" to page), null, "GET").takeIf { it.ok }?.text }.getOrNull()?.let { SiteReader.videosInText(it) }.orEmpty()
        return if (named.isNotEmpty()) {
            val headers = mapOf("Referer" to (Regex("^https?://[^/?#]+").find(p)?.value.orEmpty() + "/"), "User-Agent" to SCRIPT_AGENT)
            Streams(named.mapIndexed { i, v -> Stream(if (named.size > 1) tr("Caught on {1}, {2}", host, i + 1) else tr("Caught on {1}", host), v, 0, streamKindOf(v), headers, false, from = PAGE_FROM) }, emptyList())
        } else caughtStreams(catchOn(p, page, 15_000))
    }
    /** Hosts of players whose own pages gave their videos where CloudStream's extractors found none ([fromPlayer]), this run. */
    @kotlin.concurrent.Volatile private var ownPlayers: Set<String> = emptySet()

    /**
     * Where a source found nothing for [t]'s episode ([data]): its page on the site, looked in for its video, where the
     * person wants that ([Prefs.lookOnPage]) and the source says where the page is. Null where it can't be, or none was caught.
     */
    suspend fun onPage(t: Title, data: String, source: Source?): Streams? {
        if (!store.prefs.lookOnPage || source == null || source.addon != null || source.server != null || t.source == DIRECT || t.source == LIVE || t.trailer) return null
        val page = data.takeIf { it.startsWith("http://") || it.startsWith("https://") } ?: Title(t.name, data, t.source).siteAddress ?: t.siteAddress ?: return null
        store.asking = tr("Looking on the site's page")
        return try { withTimeoutOrNull(40_000) { caughtStreams(catchOn(page)) }?.takeIf { it.links.isNotEmpty() } }
        catch (e: CancellationException) { throw e } catch (_: Throwable) { null } finally { store.asking = null }
    }
}

/**
 * Of what a page was caught asking for, with each HLS list's text where it was read: not the parts of a master list also caught
 * (cinezo.st's player asks for its picture's list and its sound's as it plays the master), as streams of their own. Its sound
 * alone never shows a picture, so "Opening" stayed; its picture alone has no sound. Compared without their queries.
 */
internal fun withoutMastersParts(read: List<Pair<Caught, String?>>): List<Caught> {
    val parts = read.flatMap { (c, text) -> if (text == null || "#EXT-X-STREAM-INF" !in text) emptyList() else partsOf(c.url, text) }.toSet()
    return read.map { it.first }.filter { it.url.substringBefore('?') !in parts }
}

/** What the HLS list [text], read at [at], is made of: a master's lists (its pictures', its sounds'), a plain one's pieces; whole addresses without their queries. */
internal fun partsOf(at: String, text: String): List<String> = text.lines().flatMap { line ->
    val l = line.trim()
    when {
        l.isEmpty() -> emptyList()
        l.startsWith("#") -> Regex("URI=\"([^\"]+)\"").findAll(l).map { it.groupValues[1] }.toList()
        else -> listOf(l)
    }
}.mapNotNull { resolveAddress(at, it)?.substringBefore('?') }

/**
 * Which of the files a page asked for are whole videos, for the Browser's offer. A player asks for its master list, then its
 * picture's list, then its sound's: the newest is often the sound alone, which never shows a picture ("Opening" stayed as the site
 * itself played), or the first piece of one (an init.mp4). Each HLS list is read as it is asked for ([read]), and what it is made of is passed over.
 */
@Stable class WholeVideos {
    /** By list: what it is made of; null where it is no list at all (a player's ads at an address ending .m3u8). */
    private val lists = mutableStateMapOf<String, Set<String>?>()
    private fun isList(u: String) = streamKindOf(u) == "M3U8"
    fun unread(files: List<String>) = files.filter { isList(it) && it !in lists }

    fun read(url: String, text: String, at: String = url) {
        lists[url] = if (!text.trimStart().startsWith("#EXTM3U")) null else partsOf(at, text).filter { isVideoAddress(it) || isAudioAddress(it) }.toSet()
    }
    /** It couldn't be read (its server refused, or was too slow): left as it is. */
    fun failed(url: String) { if (url !in lists) lists[url] = emptySet() }

    /** The list among [files] that [u] is a part of: an HLS one that names it, a DASH one it lies beside. */
    private fun holder(u: String, files: List<String>): String? {
        val bare = u.substringBefore('?')
        return files.lastOrNull { it != u && lists[it]?.contains(bare) == true }
            ?: if (isList(u) || streamKindOf(u) == "DASH") null else files.lastOrNull { streamKindOf(it) == "DASH" && bare.startsWith(it.substringBefore('?').substringBeforeLast('/') + "/") }
    }
    private fun notOne(u: String) = u in lists && lists[u] == null

    /** Those of [files] that are whole videos, as far as is known. */
    fun all(files: List<String>) = files.filter { !notOne(it) && holder(it, files) == null }

    /** The newest whole video of [files]. While lists are being read, one already known (else the first asked for, a player's master) rather than one that may be a part. */
    fun newest(files: List<String>): String? {
        val whole = all(files)
        val waiting = files.indexOfFirst { isList(it) && it !in lists }
        return (if (waiting < 0) whole.lastOrNull() else whole.lastOrNull { files.indexOf(it) < waiting } ?: whole.firstOrNull()) ?: files.lastOrNull()
    }

    /** What is played for [u]: the list it is a part of, or that list's own; the newest whole one where it is no video. */
    fun of(u: String, files: List<String>): String {
        var at = u
        repeat(4) { at = holder(at, files) ?: return@repeat }
        return if (notOne(at)) newest(files) ?: u else at
    }
}

/** How long after a website is opened what plays its videos is made ready ([WebsiteKeeper.ahead]). */
private const val AHEAD_MS = 1_000L
/** How long CloudStream's extractors have a player to themselves before its page is looked at too; longer where memory is short, as that is a whole browser's work. */
internal const val EXTRACTORS_FIRST = 3_000L
internal const val EXTRACTORS_FIRST_SMALL = 8_000L

/** [first]'s answer, or [other]'s: asked once [first] has none, or beside it where it hasn't said within [alone] ms. The first to have one is it, and the one still going is stopped. */
internal suspend fun <T : Any> firstWithVideo(alone: Long, first: suspend () -> T?, other: suspend () -> T?): T? = coroutineScope {
    val a = async { first() }
    if (withTimeoutOrNull(alone) { a.join(); true } == true) return@coroutineScope a.await() ?: other()
    // One that fails is one with no video: the other goes on.
    val b = async { try { other() } catch (e: CancellationException) { throw e } catch (_: Throwable) { null } }
    val (got, left) = kotlinx.coroutines.selects.select { a.onAwait { it to b }; b.onAwait { it to a } }
    if (got != null) { left.cancel(); got } else left.await()
}

/** [report] posted in StreamLah's Discord by the Assistant: what to tell the person, sent or not. */
suspend fun sendReport(platform: Platform, report: String, server: String = ASSISTANT): String = try {
    val a = withTimeout(20_000) { platform.send("$server/website-report", mapOf("content-type" to "application/json"), report) }
    // Sent only when it says so: anything else at that address (an older Assistant, a page in between) is not.
    val o = runCatching { Json.parseToJsonElement(a.text).jsonObject }.getOrNull()
    if (a.ok && o?.get("ok")?.jsonPrimitive?.booleanOrNull == true) tr("Report sent to Streamlah's Discord")
    else when (o?.get("error")?.jsonPrimitive?.contentOrNull) {
        "soon" -> tr("This site was reported a few minutes ago")
        "many" -> tr("Too many reports from here. Try again in an hour")
        // Reached, and refused (a report it can't read): not Discord's doing.
        "big", "shape", "site" -> tr("The report couldn't be sent")
        else -> tr("Discord can't be reached. Try again")
    }
} catch (e: TimeoutCancellationException) { tr("Discord can't be reached. Try again") } catch (e: CancellationException) { throw e } catch (_: Throwable) { tr("Discord can't be reached. Try again") }

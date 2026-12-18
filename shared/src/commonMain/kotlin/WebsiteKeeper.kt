package com.streamlah

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * The person's websites (Extensions › Websites): added by their address and looked at ([lookAtSite]), each kept as one of
 * their servers ([ServerKind.Website]), so it syncs and is backed up as those are. What catches a video on a page is here
 * too, for websites' titles and for any source that found none ([onPage]).
 */
class WebsiteKeeper(private val store: Store) {
    private val platform get() = store.platform
    val all: List<MediaServer> get() = store.saved.servers.filter { it.kind.web }
    /** A website being looked at, as it is added: its address, and how each step stands. */
    class Looking(val address: String, val id: String) {
        val steps = mutableStateMapOf<SiteStep, StepSaid>().apply { SiteStep.entries.forEach { put(it, StepSaid(StepState.Waiting)) } }
        var map by mutableStateOf<SiteMap?>(null)
        /** The name it is added under: the person's, else the site's own ([siteName]). Kept as it was for one added already. */
        val name = androidx.compose.foundation.text.input.TextFieldState(siteName(address))
        var job: Job? = null
    }
    var looking by mutableStateOf<Looking?>(null)
        private set
    /** Websites can be read here: the device takes HTML apart. */
    val can get() = platform.dom != null

    init {
        store.library.website = { s -> platform.dom?.let { dom -> WebsiteShelf(platform, s, dom) { url -> streamsOn(url) } } }
    }

    /** Looks at [input]'s site, the steps shown as they go; kept only when [keep] is called. A website already added is looked at again. */
    fun look(input: String): String? {
        val address = websiteAddress(input) ?: return tr("That isn't a website's address")
        if (platform.dom == null) return tr("Websites can't be read on this device")
        looking?.job?.cancel()
        val id = all.firstOrNull { hostIn(it.address) == hostIn(address) }?.id ?: ("site-" + md5(address).take(12))
        val l = Looking(address, id)
        looking = l
        l.job = store.scope.launch {
            // One added already keeps the kind it was given.
            try { l.map = lookAtSite(platform, platform.dom!!, address, ::catchOn) { step, said -> l.steps[step] = said }.let { m -> all.firstOrNull { it.id == id }?.site?.kind?.let { m.copy(kind = it) } ?: m } }
            catch (e: CancellationException) { throw e } catch (x: Throwable) { l.map = SiteMap(); l.steps[SiteStep.Opens] = StepSaid(StepState.None, x::class.simpleName ?: "Error") }
            l.map?.let { saveDiagnostic(l, it) }
        }
        return null
    }
    /** The website being looked at was added already: it is updated, not added. */
    fun updating(l: Looking) = all.any { it.id == l.id }
    fun stopLooking() { looking?.job?.cancel(); looking = null }

    /** The website looked at, kept: a source where its titles were found ([asSource]), else one to open. */
    suspend fun keep(asSource: Boolean) {
        val l = looking ?: return
        val map = (l.map ?: SiteMap()).let { if (asSource) it else it.copy(works = false) }
        val had = all.firstOrNull { it.id == l.id }
        // Its name is what its titles are kept under: one added already keeps it.
        val name = had?.name ?: uniqueName(l.name.text.toString().trim().take(40).ifBlank { siteName(l.address) })
        val kept = MediaServer(l.id, ServerKind.Website, name, l.address, site = map.copy(popups = had?.site?.popups == true), label = had?.label)
        store.keepServer(kept, null)
        looking = null
        store.notice = if (had != null) tr("{1} updated", kept.shown) else tr("{1} added", kept.shown)
        if (map.works) store.showHome()
    }

    /** [s] called [name] from now on: its titles stay its own (they are kept under the name it was added with). */
    suspend fun rename(s: MediaServer, name: String) {
        val n = name.trim().take(40)
        if (n.isEmpty()) return
        store.keepServer(s.copy(label = n.takeIf { it != s.name }), null)
    }

    /** A name no other source has: the site's, with a number after it where one does. */
    private fun uniqueName(host: String): String {
        val taken = store.sources.map { it.name }.toSet() + store.saved.servers.flatMap { listOf(it.name, it.shown) }
        if (host !in taken) return host
        return (2..99).map { "$host $it" }.first { it !in taken }
    }

    fun remove(s: MediaServer) { store.removeServer(s) }

    /** Saves a sanitized report through the device's own file picker. Nothing is uploaded by StreamLah. */
    fun report(s: MediaServer) {
        store.scope.launch {
            val text = platform.read(diagnosticFile(s.id)) ?: diagnostic(s.address, s.site ?: SiteMap(), emptyMap())
            val asked = platform.saveFile("StreamLah-website-report-${siteName(s.address)}-${platform.todayAt()}.json", text) {
                store.notice = tr("Diagnostic report saved. Attach it to a GitHub issue or Discord message")
            }
            if (!asked) store.notice = tr("This device has nothing to choose a file with")
        }
    }

    private fun diagnosticFile(id: String) = "website-diagnostic-${id.filter { it.isLetterOrDigit() || it == '-' }.take(80)}.json"
    private suspend fun saveDiagnostic(l: Looking, map: SiteMap) {
        val stages = l.steps.mapKeys { it.key.word }.mapValues { (_, s) -> s.state.name + (s.note?.let { ": $it" } ?: "") }
        runCatching { platform.write(diagnosticFile(l.id), diagnostic(l.address, map, stages)) }
    }
    private suspend fun diagnostic(address: String, map: SiteMap, stages: Map<String, String>): String {
        val page = runCatching { readPage(platform, address, map.rendered) }.getOrNull()
        val fingerprint = page?.let { runCatching { SiteReader.fingerprint(platform.dom!!, it, address) }.getOrNull() }
        val result = linkedMapOf(
            "source" to map.works.toString(), "rendered" to map.rendered.toString(), "search" to (map.search != null).toString(),
            "rows" to map.rows.size.toString(), "episodes" to map.episodes.toString(), "kind" to (map.kind ?: "mixed or unknown"),
        )
        return Json { prettyPrint = true }.encodeToString(SiteDiagnostic(site = safeDiagnosticUrl(address), madeAt = platform.todayAt(), appVersion = platform.version, stages = stages, result = result, fingerprint = fingerprint))
    }
    /** Its pop-ups are let through, or blocked again (the shield's Allow this site's pop-ups). */
    suspend fun popups(s: MediaServer, on: Boolean) { store.keepServer(s.copy(site = (s.site ?: SiteMap()).copy(popups = on)), null) }
    fun of(url: String) = all.firstOrNull { siteOf(it.address) == siteOf(url) }

    /** One page looked in at a time (two where there is memory for it): each is a whole browser's work. */
    private val room = Semaphore(if (platform.lowMemory) 1 else 2)
    /** What was caught on pages lately, by the page: played again at once (the person's own press caught it, in [SiteBrowser]). */
    private val caught = HashMap<String, Pair<Long, List<Caught>>>()
    fun remember(page: String, videos: List<Caught>) { if (videos.isNotEmpty()) caught[page] = platform.now() to videos }

    /** The videos [url]'s page plays, caught out of sight; none where it has none, or there is no browser here. */
    suspend fun catchOn(url: String, referer: String? = null, limitMs: Long = 30_000): List<Caught> {
        caught[url]?.takeIf { platform.now() - it.first < 10 * 60_000 }?.let { return it.second }
        val popups = of(url)?.site?.popups == true
        return room.withPermit {
            val page = platform.hiddenPage(AdShield.script("", popups) + playScript("")) ?: return@withPermit emptyList()
            try { catchVideos(page, url, platform::now, limitMs, referer) } finally { runCatching { page.close() } }
        }.let { playable(it) }.also { remember(url, it) }
    }

    /** Of what was caught, not an HLS list that isn't one (a player's list of its ads, at an address ending .m3u8). */
    private suspend fun playable(caught: List<Caught>): List<Caught> = coroutineScope {
        caught.map { c ->
            async {
                if (!c.url.substringBefore('?').endsWith(".m3u8", true)) return@async c
                val head = runCatching { withTimeout(8_000) { platform.send(c.url, c.headers, null, "GET") } }.getOrNull() ?: return@async c
                c.takeIf { !head.ok || head.text.trimStart().startsWith("#EXTM3U") }
            }
        }.awaitAll().filterNotNull()
    }

    /** A website's episode's streams: what its page plays. */
    suspend fun streamsOn(url: String): Streams {
        // Each of the page's players (its servers): read by CloudStream's extractors, else the video its page names (OK.ru's),
        // else caught on its own page (as the site's page has it, without the site's ads). All of them, to choose between:
        // Dailymotion's last, as its servers turn away some players' connections. (The site's page itself would only play
        // the same players again, with its ads: caught only where it names none.)
        val page = runCatching { readPage(platform, url, false) }.getOrNull()
        // MacCMS direct lines expose the final media URL in player_aaaa. Read it exactly as the site's player does,
        // before opening a browser or third-party parser.
        page?.let { SiteReader.macCmsVideo(it) }?.let { video ->
            val headers = mapOf("Referer" to url, "User-Agent" to SCRIPT_AGENT)
            return Streams(listOf(Stream(tr("Caught on {1}", hostIn(url) ?: url), video, qualityOfAddress(video), streamKindOf(video), headers, false, from = PAGE_FROM)), emptyList())
        }
        val players = page?.let { SiteReader.embedsOf(platform.dom!!, it, url) }.orEmpty()
        if (players.isEmpty()) return caughtStreams(catchOn(url)).also { if (it.links.isEmpty()) throw ServerError(tr("No video was caught on its page")) }
        val found = coroutineScope { players.map { p -> async { runCatching { withTimeout(40_000) { fromPlayer(p, url) } }.getOrNull() } }.awaitAll() }.filterNotNull()
        val links = found.flatMap { it.links }.distinctBy { it.url }.sortedBy { l -> if ((hostIn(l.url) ?: "").contains("dailymotion")) 1 else 0 }
        if (links.isEmpty()) throw ServerError(tr("No video was caught on its page"))
        return Streams(links, found.flatMap { it.subtitles }.distinctBy { it.url })
    }

    /** What one player in [page] plays: as CloudStream's extractors read it, else as its page names it, else caught on it. */
    private suspend fun fromPlayer(p: String, page: String): Streams {
        runCatching { withTimeout(20_000) { store.extract(p, page) } }.getOrNull()?.takeIf { it.links.isNotEmpty() }?.let { return it }
        val host = hostIn(p) ?: p
        val named = runCatching { platform.send(p, mapOf("User-Agent" to SCRIPT_AGENT, "Referer" to page), null, "GET").takeIf { it.ok }?.text }.getOrNull()?.let { SiteReader.videosInText(it) }.orEmpty()
        if (named.isNotEmpty()) {
            val headers = mapOf("Referer" to (Regex("^https?://[^/?#]+").find(p)?.value.orEmpty() + "/"), "User-Agent" to SCRIPT_AGENT)
            return Streams(named.mapIndexed { i, v -> Stream(if (named.size > 1) tr("Caught on {1}, {2}", host, i + 1) else tr("Caught on {1}", host), v, 0, streamKindOf(v), headers, false, from = PAGE_FROM) }, emptyList())
        }
        return caughtStreams(catchOn(p, page, 15_000))
    }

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

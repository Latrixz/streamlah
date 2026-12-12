package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/**
 * Live, in a folder of its own (/tmp/slhome-<plugin>): HOMEPLUGIN=<plugin> [HOMEREPO=<repo.json>] installs a CloudStream
 * plugin, shows its Home and prints its rows and their posters, then opens the first title and asks for its streams.
 * HOMEPOSTERS=1: every title's poster and its headers (HOMEPOSTER lines).
 * HOMEALL=1: every row's first three, their streams' kinds and hosts (HOMEURL lines: each host's first, with its headers).
 * HOMEAPP=1: the whole app, the title's page from Home and its Play (pictures in /tmp/looks/app-*.png).
 * HOMEPLAY=1: the player alone. Eclipsia's LiveSports: HOMEPLUGIN=LiveSports HOMEREPO=https://cs.eclipsia.dpdns.org/repo.json
 */
@OptIn(ExperimentalTestApi::class)
class PluginHomeLive {
    @Test fun home() {
        val plugin = System.getenv("HOMEPLUGIN") ?: return
        val repo = System.getenv("HOMEREPO") ?: "https://raw.githubusercontent.com/Latrixz/cloudstream-asian/main/repo.json"
        System.setProperty("streamlah.native", File("../desktopApp/native/macos").canonicalPath)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val dir = File("/tmp/slhome-$plugin")
        val platform = DesktopPlatform(dir, File("../engine-desktop/lib").canonicalFile, scope); val store = Store(platform, scope)
        fun <T> main(f: suspend () -> T) = runBlocking(Dispatchers.Main) { f() }
        main { store.start().join() }
        if (store.saved.installed.none { it.info.internalName == plugin }) {
            main { store.accept(parseLink("streamlah://install?repo=${java.net.URLEncoder.encode(repo, "UTF-8")}&plugin=$plugin")!!) }
            val t = System.currentTimeMillis(); while (store.saved.installed.none { it.info.internalName == plugin } && System.currentTimeMillis() - t < 60_000) Thread.sleep(200)
        }
        val src = store.sources.first { s -> store.saved.installed.any { it.info.internalName == plugin && s in it.sources } }
        main { store.choose(src) }
        val t0 = System.currentTimeMillis(); Thread.sleep(500)
        while (store.homeLoading && System.currentTimeMillis() - t0 < 120_000) Thread.sleep(200)
        println("HOME error ${store.homeError} rows ${store.rows.size}")
        for (r in store.rows) { println("HOME row ${r.name} (${r.items.size})"); r.items.take(2).forEach { println("HOME    ${it.name} | ${it.url.take(120)} | poster ${it.poster?.take(160)}") } }
        if (System.getenv("HOMEPOSTERS") != null) for (r in store.rows) for (x in r.items) println("HOMEPOSTER\t${r.name}\t${x.name}\t${x.poster}\t${x.posterHeaders?.entries?.joinToString("|") { it.key + "=" + it.value }.orEmpty()}")
        if (System.getenv("HOMEALL") != null) for (r in store.rows) for (x in r.items.take(3)) {
            val dx = try { main { store.details(x) } } catch (e: Throwable) { println("HOME each ${r.name}: details failed $e"); continue }
            val dataX = dx.movieData ?: continue; val sx = try { main { withTimeout(60_000) { store.links(x, dataX) } } } catch (e: Throwable) { println("HOME each ${r.name} ${dx.title.name}: links failed $e"); continue }
            sx.links.distinctBy { it.url.substringAfter("://").substringBefore('/') }.forEach { l -> println("HOMEURL\t${dx.title.name}\t${l.url}\t${l.headers.entries.joinToString("|") { it.key + "=" + it.value }}") }
            println("HOME each ${r.name} ${dx.title.name}: ${sx.links.size} streams ${sx.links.map { it.type + (if (it.drm) "+DRM" else "") + " " + it.url.substringAfter("://").substringBefore('/') + (if (it.url.contains(".mpd")) " mpd" else "") }.distinct()}")
        }
        val t = store.rows.firstOrNull()?.items?.firstOrNull() ?: return
        val d = try { main { store.details(t) } } catch (e: Throwable) { println("HOME details failed: $e"); return }
        println("HOME details ${d.episodes.size} episodes movieData ${d.movieData?.take(200)}")
        val data = d.movieData ?: d.episodes.firstOrNull()?.data ?: return
        val s = try { main { store.links(t, data) } } catch (e: Throwable) { println("HOME links failed: $e"); null }
        println("HOME ${s?.links?.size} streams")
        s?.links.orEmpty().forEach { println("HOME    ${it.name} ${it.type} ${it.url} headers ${it.headers}") }
        if (System.getenv("HOMEAPP") != null) runDesktopComposeUiTest(1904, 1190) {
            // As a person does: the whole app, the title's page from Home, its Play.
            mainClock.autoAdvance = false
            setContent { CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(1.75f)) { Box(Modifier.size(1088.dp, 680.dp)) { App(store) } } }
            fun run(ms: Int) { val f = System.currentTimeMillis(); while (System.currentTimeMillis() - f < ms) { store.card = false; mainClock.advanceTimeByFrame(); Thread.sleep(16) } }
            fun shot(n: String) = runCatching { javax.imageio.ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File("/tmp/looks/$n.png")) }
            run(3000); shot("app-home")
            runBlocking(Dispatchers.Main) { shownNav!!.push(Screen.DetailsOf(t)) }
            run(8000); shot("app-details")
            val plays = onAllNodesWithText(tr("Play"), useUnmergedTree = true).fetchSemanticsNodes()
            println("HOME play buttons ${plays.size}")
            if (plays.isNotEmpty()) onAllNodesWithText(tr("Play"), useUnmergedTree = true)[0].performClick()
            var last = ""
            val from = System.currentTimeMillis()
            while (System.currentTimeMillis() - from < 40_000) { run(500); val p = platform.shownNow(); val now = "${p?.failure} ${p?.going} ${p?.height} stage ${shownNav?.stack?.lastOrNull()?.let { it::class.simpleName }} notice ${store.notice}"; if (now != last) { last = now; println("HOME app $now") } }
            shot("app-play")
            platform.shownNow()?.release()
        }
        if (System.getenv("HOMEPLAY") == null) { scope.cancel(); return }
        // Played as Home opens it: the player, its first stream and its failures.
        val play = Screen.Play(t, listOf(Episode(d.title.name, null, null, data, null, null, null)), 0, 0, d.background)
        runComposeUiTest {
            setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(), LocalWide provides true) { Box(Modifier.size(1240.dp, 780.dp).background(Ink.base)) { PlayerScreen(play, Nav()) } } }
            mainClock.autoAdvance = false
            val from = System.currentTimeMillis(); var shown = 0L; var last = ""
            for (i in 0 until 900) {
                mainClock.advanceTimeByFrame(); Thread.sleep(50); val p = platform.shownNow()
                if (shown == 0L && p?.showing == true) { shown = System.currentTimeMillis() - from; println("HOME showing after $shown ms") }
                val now = "${p?.failure} ${p?.going} ${p?.height}"; if (now != last) { last = now; println("HOME player $now") }
                if (shown > 0 && System.currentTimeMillis() - from > shown + 6000) break
            }
            runCatching { javax.imageio.ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File("/tmp/looks/home-play.png")) }
            platform.shownNow()?.let { println("HOME at ${it.positionMs} going ${it.going} h ${it.height}") }
            platform.shownNow()?.release()
        }
        scope.cancel()
    }
}

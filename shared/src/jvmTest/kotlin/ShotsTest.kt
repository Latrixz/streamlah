package com.streamlah

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import java.io.File
import kotlin.test.Test

/** SHOTS=<dir> [DATA=<app data copy>]: the computer app's screens, for the README and the release. */
@OptIn(ExperimentalTestApi::class)
class ShotsTest {
    @Test fun shots() {
        val out = File(System.getenv("SHOTS") ?: return).apply { mkdirs() }
        coil3.SingletonImageLoader.setSafe { c -> coil3.ImageLoader.Builder(c).components { add(AvifDecoder.Factory()) }.build() }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val platform = DesktopPlatform(File(System.getenv("DATA") ?: "/tmp/slshots"), File("../engine-desktop/lib").canonicalFile, scope)
        val store = Store(platform, scope)
        runBlocking(Dispatchers.Main) {
            store.start().join()
            store.sources.firstOrNull { it.plugin == "Kisskh" }?.let { store.choose(it) }
        }
        fun shoot(name: String, w: Int, h: Int, settle: Int = 9000, go: suspend (Nav) -> Unit = {}) = runDesktopComposeUiTest((w * 1.75f).toInt(), (h * 1.75f).toInt()) {
            // Before the content: a home that never stops moving would leave setContent waiting for it to rest.
            mainClock.autoAdvance = false
            setContent { CompositionLocalProvider(LocalDensity provides Density(1.75f)) { Box(Modifier.size(w.dp, h.dp)) { App(store) } } }
            fun run(ms: Int) { val t = System.currentTimeMillis(); while (System.currentTimeMillis() - t < ms) { mainClock.advanceTimeByFrame(); Thread.sleep(16) } }
            run(1500)
            runBlocking(Dispatchers.Main) { go(shownNav!!) }
            run(settle)
            shownNav?.let { println("SHOT $name stage=${it.stage} art=${it.art} lead=${it.lead?.name}") }
            javax.imageio.ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(out, "$name.png"))
            println("SHOT $name")
        }
        // As the Mac app draws a 1920x1200 window: larger than one point a pixel.
        val (w, h) = 1088 to 680
        // ONLY=live (a fresh DATA): Live TV, with Cinemeta for a home and two countries' free channels.
        if (System.getenv("ONLY") == "live") {
            runBlocking(Dispatchers.Main) {
                if (store.saved.addons.isEmpty()) store.addAddon("https://v3-cinemeta.strem.io/manifest.json").await()
                if (store.saved.playlists.isEmpty()) for (c in listOf("sg", "my")) store.live.add(IPTV_ORG + "$c.m3u", c.uppercase())
                store.homeSources.firstOrNull()?.let { store.choose(it) }
            }
            shoot("live-home", w, h, 16000)
            shoot("live-all", w, h) { it.push(Screen.LiveChannels()) }
            shoot("live-countries", w, h) { it.tab = Tab.Settings; it.push(Screen.LiveCountries()) }
            shoot("live-settings", w, h) { it.tab = Tab.Settings; it.push(Screen.Setting(Part.Live)) }
            scope.cancel(); return
        }
        if (System.getenv("ONLY") == "people") { runBlocking(Dispatchers.Main) { if (store.profiles.size < 3) { store.saveProfile(null, "Mei", 5, Room.Pink, Accent.Pink, null, false); store.saveProfile(null, "Daniel", 9, Room.Ink, Accent.Blue, "1234", true); store.saveProfile(null, "Kids", 14, Room.Light, Accent.Orange, null, false) } }; shoot("profiles", w, h) { it.push(Screen.Profiles) }; shoot("sync", w, h) { it.tab = Tab.Settings; it.push(Screen.Setting(Part.Sync)) }; scope.cancel(); return }
        shoot("home", w, h, 16000)
        // Something saved, sorted by itself, and a collection of one's own.
        runBlocking(Dispatchers.Main) {
            val all = store.rows.flatMap { it.items }.distinctBy { it.key }
            all.take(7).forEach { if (!store.isSaved(it)) store.toggleSaved(it) }
            if (store.saved.collections.isEmpty()) { val c = store.newCollection("Weekend binge", all.getOrNull(8)); all.drop(9).take(3).forEach { store.toggleIn(c, it) }; store.newCollection("With family", all.getOrNull(2)) }
        }
        val first = store.rows.firstOrNull()?.items?.getOrNull(1)
        if (first != null) shoot("details", w, h) { it.push(Screen.DetailsOf(first)) }
        shoot("explore", w, h) { it.tab = Tab.Explore }
        shoot("library", w, h) { it.tab = Tab.Library }
        shoot("search", w, h, 12000) { it.tab = Tab.Search; it.query.edit { replace(0, length, "love") } }
        shoot("settings", w, h) { it.tab = Tab.Settings }
        shoot("party", w, h) { it.party = PartyView.Room }
        // Who's watching, and sync.
        runBlocking(Dispatchers.Main) {
            if (store.profiles.size < 3) { store.saveProfile(null, "Mei", 5, Room.Pink, Accent.Pink, null, false); store.saveProfile(null, "Daniel", 9, Room.Ink, Accent.Blue, "1234", true); store.saveProfile(null, "Kids", 14, Room.Light, Accent.Orange, null, false) }
        }
        shoot("profiles", w, h) { it.push(Screen.Profiles) }
        shoot("sync", w, h) { it.tab = Tab.Settings; it.push(Screen.Setting(Part.Sync)) }
        scope.cancel()
    }
}

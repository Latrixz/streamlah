package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/** The Tracking panel of a title's page, with a finger and with a remote: what is set goes to every tracker ticked. LOOKS=<dir>: its pictures. */
@OptIn(ExperimentalTestApi::class)
class TrackingPanelTest {
    private val scope = CoroutineScope(SupervisorJob())
    private class Net(real: Platform, tv: Boolean) : Platform by real {
        val sent = java.util.concurrent.CopyOnWriteArrayList<String>(); override val isTv = tv
        override suspend fun read(name: String): String? = null; override suspend fun write(name: String, text: String) {}
        override suspend fun secret(name: String) = if (name.startsWith("trackers-") && "more" !in name) """{"Simkl":{"token":"a"},"AniList":{"token":"b"}}""" else null
        override suspend fun keepSecret(name: String, text: String?) {}
        override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer {
            sent += "$url $body"
            val text = when { "SaveMediaListEntry" in body.orEmpty() -> """{"data":{"SaveMediaListEntry":{"id":1}}}"""
                "mediaListEntry" in body.orEmpty() -> """{"data":{"Media":{"episodes":10,"mediaListEntry":{"status":"CURRENT","progress":7}}}}"""; "/sync/" in url -> "{}"; else -> return Answer(404, ByteArray(0)) }
            return Answer(200, text.encodeToByteArray())
        }
        override suspend fun fetch(url: String): String = throw EngineError("HTTP 404")
    }
    private val t = Title("Psyren", "/p", "x/S", type = "Anime", year = 2026)
    private val d = Details(t, null, null, emptyList(), null, null, (1..10).map { Episode("Episode $it", 1, it, "e$it", null, null, null) }, emptyList(), ids = mapOf("mal" to "10", "anilist" to "20"))

    @Test fun setsEveryTracker() { for (lang in listOf("en", "ta", "zh")) for (tv in listOf(false, true)) runComposeUiTest {
        runBlocking { Lang.use(lang) }
        try {
            val net = Net(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), tv); val store = Store(net, scope); val nav = Nav()
            runBlocking { store.trackers.load() }
            fun there(k: Tracker, seen: Int, ref: String) = k to listOf(Listed(Title("PSYREN", "20", ANILIST, type = "Anime", year = 2026), OnList.Watching, seen = seen, total = 10, number = seen + 1, ref = ref, rating = 8))
            store.trackers.lists.all = mapOf(there(Tracker.AniList, 7, "1:20"), there(Tracker.Simkl, 5, "shows:5"))
            assertEquals(listOf(Tracker.Simkl, Tracker.AniList), store.savedWhere(t).tracked.map { it.first })
            nav.tracking = TrackingOf(t, d, Tracker.AniList)
            setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(tv), LocalWide provides tv) { Box(Modifier.size(if (tv) 960.dp else 390.dp, if (tv) 540.dp else 760.dp).background(Ink.base)) { nav.tracking?.let { TrackingPanel(it, nav, Modifier) } } } }
            repeat(10) { Thread.sleep(30); mainClock.advanceTimeBy(100); waitForIdle() }
            fun shot(name: String) { System.getenv("LOOKS")?.let { dir -> File(dir).mkdirs(); File(dir, "tracking-$lang-${if (tv) "tv" else "phone"}-$name.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) } }
            shot("1"); onNodeWithText(tr("{1} of {2}", 7, 10)).assertExists()
            if (tv) onNode(isFocused()).performKeyInput { pressKey(Key.DirectionRight) } else onAllNodesWithText("+", useUnmergedTree = true)[0].performTouchInput { click() }
            waitForIdle(); shot("2"); onNodeWithText(tr("{1} of {2}", 8, 10)).assertExists()
            net.sent.clear(); onNodeWithText(tr("Save")).performClick(); waitForIdle(); assertNull(nav.tracking)
            for (i in 0 until 100) { if (net.sent.size >= 2) break; Thread.sleep(20) }
            assertTrue(net.sent.any { "SaveMediaListEntry" in it && """"progress":8""" in it }, net.sent.joinToString("\n"))
            assertTrue(net.sent.any { "simkl.com/sync/history" in it && """"number":8""" in it && """"number":9""" !in it }, net.sent.joinToString("\n"))
        } finally { runBlocking { Lang.use("en") } }
    } }
}

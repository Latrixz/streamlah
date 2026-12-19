package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/**
 * Tsundoku's novel extensions on a computer, the whole way (GitHub issue 25): TSUNDOKU=<extension's package end, or 1 for
 * Baka-Tsuki> [FIND=<title>] adds NovelSourcery's list by Tsundoku's link, installs it (its .jar in the engine's process),
 * browses or searches, opens a title and reads a chapter in the novel reader. Pictures in /tmp/looks/tsundoku-*.png. Live.
 */
@OptIn(ExperimentalTestApi::class)
class TsundokuLive {
    @Test fun reads() {
        val ext = System.getenv("TSUNDOKU")?.let { if (it == "1") "bakatsuki" else it } ?: return
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val dir = File("/tmp/sl-tsundoku").apply { deleteRecursively(); mkdirs() }
        val platform = DesktopPlatform(dir, File("../engine-desktop/lib").canonicalFile, scope); val store = Store(platform, scope)
        fun <T> main(f: suspend () -> T) = runBlocking(Dispatchers.Main) { f() }
        main { store.start().join() }
        assertTrue(main { store.addRepo("tsundoku://add-repo?url=https%3A%2F%2Fraw.githubusercontent.com%2Fnovelsourcery%2Fextensions%2Frepo%2Findex.min.json").await() }, "list: ${store.notice}")
        val repo = store.saved.repos.single()
        println("TSUNDOKU list ${repo.name} ${repo.url} manga=${repo.manga} tsundoku=${repo.hostNovel} ${repo.plugins.size}")
        assertTrue(repo.hostNovel && repo.plugins.size > 100)
        val info = repo.plugins.first { it.internalName.endsWith(".$ext") }
        main { store.toggleInstall(info, repo).join() }
        val installed = store.saved.installed.first { it.info.internalName == info.internalName }
        println("TSUNDOKU installed ${installed.path} ${installed.sources}")
        val src = store.sources.first { it in installed.sources }
        assertTrue(src.hostNovel); assertTrue(src in store.homeSources, "a source on Home")
        val titles = main { System.getenv("FIND")?.let { q -> store.search(src, q)?.items } ?: store.pages(Row("", emptyList(), MangaParts.POPULAR, true), src, kept = false)!!.let { p -> p.next()?.join(); p.items } }
        println("TSUNDOKU ${titles.size} titles: ${titles.take(3).map { it.name + " " + it.type }}")
        assertTrue(titles.isNotEmpty() && titles.all { it.type == NovelParts.KIND })
        val (t, d) = main { titles.take(6).firstNotNullOf { t -> store.details(t).takeIf { it.episodes.isNotEmpty() }?.let { t to it } } }
        println("TSUNDOKU ${d.title.name} (${d.title.type}): ${d.episodes.size} chapters, first ${d.episodes.first().name}")
        assertEquals(NovelParts.KIND, d.title.type)
        val passages = main { store.novelChapter(d.title, d.episodes.first()) }
        println("TSUNDOKU ${passages.size} passages: ${passages.take(3)}")
        assertTrue(passages.size > 3)
        val firstWords = passages.filterIsInstance<Passage.Text>().first { it.text.length > 40 }.text.take(30)
        File("/tmp/looks").mkdirs()
        runComposeUiTest {
            val nav = Nav()
            fun shot(n: String) = runCatching { javax.imageio.ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File("/tmp/looks/tsundoku-$n.png")) }
            var page: Screen by androidx.compose.runtime.mutableStateOf(Screen.Extensions(Kind.Novels))
            setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(), LocalWide provides true) { Box(Modifier.size(1240.dp, 780.dp).background(Ink.base)) {
                when (val p = page) { is Screen.Extensions -> ExtensionsScreen(remember(p) { p }, nav); is Screen.DetailsOf -> androidx.compose.runtime.key(p) { DetailsScreen(p, nav) }; is Screen.Novel -> NovelReaderScreen(remember(p) { p }, nav); else -> {} }
            } } }
            waitForIdle(); onNodeWithText("NovelSourcery").assertExists(); shot("novels-page")
            // A title with no chapters yet (a wiki's series not translated), and the first with some: as their pages show them.
            val bare = main { titles.take(6).firstOrNull { store.details(it).episodes.isEmpty() } }
            for ((n, x) in listOfNotNull(bare?.let { "bare" to it }, "title" to t)) {
                page = Screen.DetailsOf(x); val at = System.currentTimeMillis()
                var shown = false
                while (System.currentTimeMillis() - at < 15_000) { mainClock.advanceTimeBy(200); Thread.sleep(100)
                    if (!shown && (onAllNodesWithText(tr("Nothing to read yet")).fetchSemanticsNodes().isNotEmpty() || onAllNodesWithText("Prologue", substring = true).fetchSemanticsNodes().isNotEmpty())) { shown = true; println("TSUNDOKU $n shown after ${System.currentTimeMillis() - at} ms") } }
                println("TSUNDOKU $n shown=$shown"); shot(n)
            }
            page = Screen.Novel(d.title, d.episodes, 0)
            val start = System.currentTimeMillis()
            while (System.currentTimeMillis() - start < 20_000) { mainClock.advanceTimeBy(200); Thread.sleep(100); if (onAllNodesWithText(firstWords, substring = true).fetchSemanticsNodes().isNotEmpty()) break }
            mainClock.advanceTimeBy(1000); shot("reader")
            onAllNodesWithText(firstWords, substring = true).onFirst().assertExists()
        }
        scope.cancel()
    }
}

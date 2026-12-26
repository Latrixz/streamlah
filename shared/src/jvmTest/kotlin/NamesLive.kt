package com.streamlah

import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/** Issue 53 on the real site: VMovies' Netflix row with its names whole, and a Hindi trailer and clip for its titles. NAMES=1. */
class NamesLive {
    @Test fun vmovies() = runBlocking<Unit> {
        if (System.getenv("NAMES") == null) return@runBlocking
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val store = Store(DesktopPlatform(File("/tmp/sl-names"), File("../engine-desktop/lib").canonicalFile, scope), scope); store.start().join()
        if (store.saved.repos.none { it.vega }) assertTrue(store.addRepo("https://cdn.jsdelivr.net/gh/Zenda-Cross/vega-providers@main/manifest.json").await())
        val repo = store.saved.repos.first { it.vega }; val p = repo.plugins.first { it.name == "VMovies" }
        val i = store.installed(repo, p) ?: run { store.toggleInstall(p, repo).join(); store.installed(repo, p)!! }
        val plugins = VegaPlugins(store.platform) { _, _ -> }
        val source = VegaParts.source(i.info, i.key)
        val row = VegaParts.titles(plugins.call(i, "posts", kotlinx.serialization.json.JsonArray(listOf(kotlinx.serialization.json.JsonPrimitive("web-series/netflix"), kotlinx.serialization.json.JsonPrimitive(1))), 60_000), source)
        for (t in row) println("NAMES ${t.name} | ${t.full} | ${t.score} | ${factsIn(t.whole)}")
        assertTrue(row.count { it.full != null } > row.size / 2)
        store.setPrefs { it.copy(audio = "Hindi") }
        for (t in row.take(6)) {
            val d = withTimeoutOrNull(60_000) { runCatching { store.details(t) }.onFailure { println("NAMES details: $it") }.getOrNull() }
            suspend fun say(f: TrailerFound) = "${f.data} ${f.lang} clip=${f.clip} page=${f.page} outside=${f.outside} links=${runCatching { store.trailerStreams(f)?.links?.size }.getOrNull()}"
            println("NAMES ${t.name} [${d?.title?.name} | ${d?.title?.full?.take(60)}] ids=${d?.ids}\n   hindi: ${say(store.dubbedTrailer(t, d, "Hindi"))}\n   clip: ${say(store.dubbedTrailer(t, d, "Hindi", clip = true))}\n   own: ${say(store.trailer(t, d))}")
        }
    }
}

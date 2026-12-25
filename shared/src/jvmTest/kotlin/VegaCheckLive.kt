package com.streamlah

import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/**
 * Zenda-Cross's Vega providers checked as Check sources checks them, on the real sites:
 * VEGA_CHECK=EonMovies,MKVDrama (their names) or VEGA_CHECK=all.
 */
class VegaCheckLive {
    @Test fun checks() = runBlocking<Unit> {
        val want = System.getenv("VEGA_CHECK")?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() } ?: return@runBlocking
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val platform = DesktopPlatform(File("/tmp/sl-vega-check"), File("../engine-desktop/lib").canonicalFile, scope); val store = Store(platform, scope)
        store.start().join()
        val list = "https://cdn.jsdelivr.net/gh/Zenda-Cross/vega-providers@main/manifest.json"
        if (store.saved.repos.none { it.vega }) assertTrue(store.addRepo(list).await())
        val repo = store.saved.repos.first { it.vega }
        val chosen = repo.plugins.filter { want == listOf("all") || want.any { w -> it.name.equals(w, true) } }
        for (p in chosen) if (store.installed(repo, p) == null) store.toggleInstall(p, repo).join()
        val these = store.checkable.filter { s -> s.vega && chosen.any { it.name == s.name } }
        println("VEGA checking ${these.size}: ${these.map { it.name }}")
        store.checkAll(these)
        for (s in these) {
            val c = store.checks[s.id]
            val down = repo.plugins.firstOrNull { it.name == s.name }?.status == 0
            println("VEGA ${s.name}${if (down) " (marked Down)" else ""}: ${c?.health} · ${c?.note} · ${(c?.ms ?: 0) / 1000} s · starts ${c?.start} ms · ${c?.bits?.let(::megabits)} Mbps of ${c?.needs?.let(::megabits)}")
        }
    }
}

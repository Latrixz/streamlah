package com.streamlah

import kotlinx.coroutines.*
import java.io.File
import kotlin.test.Test

/** The new Search beside the old, against real sources: SEARCH="harry potter|哈利波特" [FROM=<how many of the first list's extensions>] prints when each shows its first titles, and what is found once joined. */
class SearchOnceLive {
    @Test fun beside() {
        val words = System.getenv("SEARCH")?.split("|") ?: return
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main); fun <T> main(b: suspend () -> T): T = runBlocking(Dispatchers.Main) { b() }
        val dir = File("/tmp/slsearch"); val store = Store(DesktopPlatform(dir, File("../engine-desktop/lib").canonicalFile, scope), scope)
        main { store.start().join(); if (store.saved.repos.isEmpty()) { store.addRepo("https://raw.githubusercontent.com/Latrixz/cloudstream-asian/main/repo.json").join() } }
        val want = System.getenv("FROM")?.toInt() ?: 14
        main { for (r in store.saved.repos) for (p in r.plugins.take(60)) { if (store.saved.installed.size >= want) break; if (store.saved.installed.none { it.info.internalName == p.internalName }) withTimeoutOrNull(20_000) { store.toggleInstall(p, r).join() } } }
        println("LIVE ${store.saved.installed.size} extensions, ${store.sources.size} sources")
        for (w in words) {
            // Each after a search of its own words has warmed the connections, whichever is first.
            fun new() {
                val from = System.currentTimeMillis(); fun at() = System.currentTimeMillis() - from
                main { store.findTitles(w, null, true, Exploring.Films, false) }
                var first = 0L; while (at() < 40_000) { val (n, busy) = main { val r = store.titles.run; (r?.takeIf { it.query == w }?.arrivals?.size ?: 0) to (r?.query != w || r.busy) }; if (first == 0L && n > 0) first = at(); if (!busy) break; Thread.sleep(20) }
                val r = main { store.titles.run!! }; println("LIVE new “$w”: first after $first ms, all after ${at()} ms; ${r.answered} of ${r.total}, ${r.failed} failed, english ${r.english}")
                val j = joinTitles(r.arrivals, w, r.english); println("LIVE   ${r.arrivals.sumOf { it.items.size }} titles are ${j.titles.size} + ${j.besides.size}: " + j.titles.take(8).joinToString { "${it.title.name} ${it.title.year ?: ""}×${it.at.size}" })
            }
            fun old() {
                val t = System.currentTimeMillis(); main { store.find(w, null, null, true) }; var f = 0L
                while (System.currentTimeMillis() - t < 60_000) { val (n, busy) = main { store.finder.results.size to store.finder.busy }; if (f == 0L && n > 0) f = System.currentTimeMillis() - t; if (!busy && store.finder.query == w) break; Thread.sleep(20) }
                println("LIVE old “$w”: first after $f ms, all after ${System.currentTimeMillis() - t} ms, ${main { store.finder.results.size }} rows")
            }
            old(); main { store.titles.clear() }; new(); old(); main { store.titles.clear() }; new()
        }
        scope.cancel()
    }
}

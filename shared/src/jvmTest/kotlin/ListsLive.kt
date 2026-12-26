package com.streamlah

import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.File
import kotlin.test.Test

/** LISTS=1: every list AIOlist's directory names, and known Mihon and Aniyomi lists by each of their addresses, read as the Add box reads them, through the real engine. Live. */
class ListsLive {
    @Test fun read() {
        if (System.getenv("LISTS") == null) return
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val dir = File("/tmp/sl-lists").apply { deleteRecursively(); mkdirs() }
        val platform = DesktopPlatform(dir, File("../engine-desktop/lib").canonicalFile, scope); val store = Store(platform, scope)
        runBlocking {
            store.start().join()
            val at = "https://raw.githubusercontent.com/Latrixz/cloudstream-asian/main/directory.json"
            val named = Directory.read(at, platform.fetch(at)).orEmpty()
            println("LISTS directory names ${named.size}: ${named.groupingBy { it.kind }.eachCount()}")
            val raw = "https://raw.githubusercontent.com"
            val bases = listOf("keiyoushi/extensions/repo", "yuzono/manga-repo/repo", "yuzono/anime-repo/repo", "novelsourcery/extensions/repo", "Secozzi/aniyomi-extensions/refs/heads/repo", "salmanbappi/extensions-repo/main",
                "aniyomiorg/aniyomi-extensions/repo", "Claudemirovsky/cursedyomi-extensions/repo", "IReaderorg/IReader-extensions/repov2", "komikku-app/extensions/repo")
            val all = named.map { it.kind to it.url } + bases.flatMap { b -> listOf("index.pb", "index.json", "index.min.json", "repo.json").map { "form" to "$raw/$b/$it" } } +
                bases.map { b -> "page" to "https://github.com/" + b.split('/').take(2).joinToString("/") }
            val room = Semaphore(8)
            all.distinct().map { (kind, u) -> async {
                room.withPermit {
                    val t = System.currentTimeMillis()
                    val said = withTimeoutOrNull(40_000) { when (val f = store.whatIs(u)) {
                        is LinkIs.OfList -> "OK ${f.kind} ${f.repo.plugins.size} \"${f.repo.name}\" at ${f.repo.url.takeIf { it != u } ?: "same"}" + if (f.repo.plugins.size < 4) " FEW ${f.repo.plugins.map { it.name }}" else ""
                        is LinkIs.OfAddon -> "OK addon ${f.addon.name}"; is LinkIs.OfNuvio -> "OK nuvio ${f.list.scrapers.size}"
                        is LinkIs.OfDirectory -> "OK directory ${f.lists}"; is LinkIs.Unknown -> "BAD ${f.why}"; else -> "OTHER ${f::class.simpleName}"
                    } } ?: "BAD slow"
                    println("LISTS [$kind] $u -> $said (${System.currentTimeMillis() - t} ms)")
                }
            } }.awaitAll()
        }
        scope.cancel()
    }
}

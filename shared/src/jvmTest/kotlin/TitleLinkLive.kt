package com.streamlah

import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/**
 * A title sent by link from one Streamlah to another that has nothing installed, with a real extension: TITLE_LINK=<the Assistant's
 * address, as `npx wrangler dev --local` in bot/ gives it>. Shared from the first; followed on the second, its extension
 * installed, its page read and a stream of it found.
 */
class TitleLinkLive {
    @Test fun sentAndOpened() {
        val at = System.getenv("TITLE_LINK") ?: return
        System.setProperty("streamlah.native", File("../desktopApp/native/macos").canonicalPath)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main); var copied = ""
        fun <T> main(f: suspend () -> T) = runBlocking(Dispatchers.Main) { f() }
        fun until(what: String, ms: Long = 90_000, ok: () -> Boolean) { val t = System.currentTimeMillis(); while (!main { ok() }) { if (System.currentTimeMillis() - t > ms) fail("waited for $what"); Thread.sleep(200) } }
        fun device(name: String): Store {
            val real = DesktopPlatform(File("/tmp/sltitle-$name").apply { deleteRecursively(); mkdirs() }, File("../engine-desktop/lib").canonicalFile, scope)
            val p = object : Platform by real {
                override fun copy(text: String): Boolean { copied = text; return true }
                override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer = real.send(url.replace(ASSISTANT, at), headers, body, method)
            }
            return Store(p, scope).also { s -> main { s.start().join() } }
        }
        val repo = "https://raw.githubusercontent.com/Latrixz/cloudstream-asian/main/repo.json"; val plugin = System.getenv("DESK") ?: "Kisskh"
        val a = device("a"); main { a.accept(Link(Gives.List, repo, listOf(plugin))).join() }
        val src = main { a.sources.first { s -> a.saved.installed.any { it.info.internalName == plugin && s in it.sources } } }
        val t = main { a.search(src, System.getenv("FIND") ?: "Queen of Tears")!!.items.first() }
        main { shareTitle(a, Nav(), t) }; until("the link") { copied.isNotEmpty() }
        println("TITLE shared $copied")
        val b = device("b"); val nav = Nav(); val link = parseLink(copied.lines().last())!!; assertEquals(Gives.Title, link.gives)
        main { openTitleLink(b, nav, link.address) }; until("the question") { nav.sheet != null }
        println("TITLE asks ${nav.sheet!!.actions.map { it.first }}: ${nav.sheet!!.note}")
        main { nav.sheet!!.actions[0].second() }; until("its page") { nav.stack.isNotEmpty() }
        val got = (nav.stack.single() as Screen.DetailsOf).title; val d = main { b.details(got) }
        println("TITLE opened ${got.name} on ${got.source}: ${d.episodes.size} episodes")
        assertEquals(t.name, got.name); val s = main { withTimeout(90_000) { b.links(got, d.episodes.firstOrNull()?.data ?: d.movieData!!) } }
        println("TITLE streams ${s.links.size}, first ${s.links.firstOrNull()?.name}"); assertTrue(s.links.isNotEmpty())
    }
}

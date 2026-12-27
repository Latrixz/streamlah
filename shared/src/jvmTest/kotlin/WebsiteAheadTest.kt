package com.streamlah

import kotlinx.coroutines.*
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.*

/** What a website's first video waits for is made ready as the first of them is opened ([WebsiteKeeper.ahead]), not once Play is pressed. */
class WebsiteAheadTest {
    private class Here(scope: CoroutineScope, override val lowMemory: Boolean) : Platform by DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope) {
        val ahead = AtomicInteger(); val lists = AtomicInteger()
        override suspend fun siteAhead() { ahead.incrementAndGet() }
        override suspend fun read(name: String): String? = null.also { if (name == "filters-easylist.txt") lists.incrementAndGet() }
        override suspend fun write(name: String, text: String) {}
        override suspend fun fetch(url: String): String = error("Nothing is asked of the network here")
    }
    private fun site(id: String) = MediaServer(id, ServerKind.Website, id, "https://$id.example", site = SiteMap())

    @Test fun readyOnceFromTheFirstOpened() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val p = Here(scope, false); val store = Store(p, scope)
            delay(1_500); assertEquals(0, p.ahead.get(), "nothing is started where no website is opened")
            store.library.shelf(site("one")); store.library.shelf(site("two"))
            withTimeout(10_000) { while (p.ahead.get() == 0 || (FilterLists.now == null && p.lists.get() == 0)) delay(50) }
            delay(1_500); assertEquals(1, p.ahead.get(), "started once")
        } finally { scope.cancel() }
    }

    @Test fun notWhereMemoryIsShort() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val p = Here(scope, true); Store(p, scope).library.shelf(site("one"))
            delay(1_800); assertEquals(0, p.ahead.get())
        } finally { scope.cancel() }
    }
}

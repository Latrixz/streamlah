package com.streamlah

import kotlinx.coroutines.*
import kotlin.test.*

class PageRoomTest {
    private var clock = 0L
    private suspend fun settle() = repeat(20) { yield() }

    /** Three ask for two pages: the third's wait is told, and only it goes in the app's log. */
    @Test fun lineTimed() = runBlocking {
        val all = ArrayList<String>(); val log = ArrayList<String>()
        val room = PageRoom(2, { clock }, all::add, log::add)
        val ends = List(3) { CompletableDeferred<Unit>() }
        val asks = ends.map { e -> launch { room.page("check") { e.await() } } }
        settle(); clock = 15_000; ends[0].complete(Unit); ends[1].complete(Unit)
        settle(); clock = 18_500; ends[2].complete(Unit); asks.joinAll()
        assertEquals(listOf("waited 0.0 s, 0 there before, open 15.0 s", "waited 0.0 s, 1 there before, open 15.0 s", "waited 15.0 s, 2 there before, open 3.5 s").map { "hidden page (check): $it" }, all)
        assertEquals(all.takeLast(1), log)
    }

    /** One stopped while it stands in line says so and leaves the line; a failure in a page gives the page back. */
    @Test fun givenUpInLine() = runBlocking {
        val all = ArrayList<String>()
        val room = PageRoom(1, { clock }, all::add)
        val end = CompletableDeferred<Unit>()
        val first = launch { runCatching { room.page("video") { end.await(); error("no") } } }
        settle()
        val second = launch { room.page("video") { fail("stopped before its page") } }
        settle(); clock = 3_000; second.cancelAndJoin(); clock = 5_000; end.complete(Unit); first.join()
        assertEquals(listOf("hidden page (video): waited 3.0 s, 1 there before, given up in line", "hidden page (video): waited 0.0 s, 0 there before, open 5.0 s"), all)
        assertEquals(1, withTimeout(1_000) { room.page("video") { 1 } })
    }

    /** The newest goes first, and before it one asked for again. */
    @Test fun newestFirst() = runBlocking {
        val room = PageRoom(1, { clock }); val order = ArrayList<String>(); val end = CompletableDeferred<Unit>()
        val turns = List(4) { PageRoom.Turn() }
        val asks = turns.mapIndexed { i, t -> launch { room.page("check", t) { order += "$i"; if (i == 0) end.await() } }.also { settle() } }
        assertFalse(turns[0].inLine); assertTrue(turns[1].inLine)
        room.first(turns[1]); end.complete(Unit); asks.joinAll()
        assertEquals(listOf("0", "1", "3", "2"), order)
    }

    /** Asked for and stopped from many threads at once: never more pages than there are, and none lost. */
    @Test fun neverMorePages() = runBlocking {
        val room = PageRoom(2, System::currentTimeMillis)
        val open = java.util.concurrent.atomic.AtomicInteger(); val most = java.util.concurrent.atomic.AtomicInteger()
        withContext(Dispatchers.Default) {
            repeat(2_000) { i ->
                val j = launch { room.page("check") { most.accumulateAndGet(open.incrementAndGet(), ::maxOf); try { yield() } finally { open.decrementAndGet() } } }
                if (i % 3 == 0) launch { yield(); j.cancel() }
            }
        }
        assertEquals(2, most.get()); assertEquals(0, open.get())
        val both = CompletableDeferred<Unit>()
        withTimeout(2_000) { val a = launch { room.page("check") { both.await() } }; launch { room.page("check") { both.complete(Unit) } }; a.join() }
    }
}

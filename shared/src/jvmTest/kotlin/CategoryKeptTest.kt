package com.streamlah

import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/** A category opened again (from Home's tiles) shows what was loaded, not a fresh load: the same filters and search, within a while. */
class CategoryKeptTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private fun store(): Store {
        val real = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)
        val p = object : Platform by real {
            override suspend fun read(name: String): String? = null
            override suspend fun write(name: String, text: String) {}
        }
        return Store(p, scope).also { runBlocking { it.start().join() } }
    }

    @Test fun keptWhileFresh() {
        val s = store()
        // A SkyStream plugin's categories bring nothing, without asking anything of the network.
        val src = Source("Sky", "sky-x", sky = true)
        val c = Category("films", "Films", emptyList(), emptyList())
        val first = s.keptCategoryPages(src, c, emptyMap(), "")
        assertSame(first, s.keptCategoryPages(src, c, emptyMap(), ""), "the same category again: the same titles")
        val genre = s.keptCategoryPages(src, c, mapOf("genre" to "drama"), "")
        assertNotSame(first, genre, "another filter: its own")
        assertSame(first, s.keptCategoryPages(src, c, emptyMap(), ""), "back to no filter: kept")
        assertSame(genre, s.keptCategoryPages(src, c, mapOf("genre" to "drama"), ""))
        assertNotSame(first, s.keptCategoryPages(src, c, emptyMap(), "dune"), "a search: its own")
        assertNotSame(first, s.keptCategoryPages(src, c.copy(id = "shows"), emptyMap(), ""), "another category: its own")
    }
}

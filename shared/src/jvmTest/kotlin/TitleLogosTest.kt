package com.streamlah

import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/** A title's logo once looked for is kept on the device: the app started again knows it (or that it has none) at once, and the list keeps its newest. */
class TitleLogosTest {
    @Test fun keptAcrossStarts() = runBlocking {
        val dir = File.createTempFile("logos", "").apply { delete(); mkdirs(); deleteOnExit() }
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        val first = TitleLogos(DesktopPlatform(dir, dir, scope), scope)
        assertNull(first.of("TMDB|movie/1"))
        first.keep("TMDB|movie/1", "https://image.tmdb.org/t/p/w500/dune.png"); first.keep("src|a", null)
        assertEquals("https://image.tmdb.org/t/p/w500/dune.png", first.of("TMDB|movie/1")); assertEquals("", first.of("src|a"))
        withTimeout(5_000) { while (!File(dir, "logos.json").exists()) delay(100) }
        val again = TitleLogos(DesktopPlatform(dir, dir, scope), scope)
        withTimeout(5_000) { while (again.of("TMDB|movie/1") == null) delay(20) }
        assertEquals("https://image.tmdb.org/t/p/w500/dune.png", again.of("TMDB|movie/1")); assertEquals("", again.of("src|a"))
        scope.cancel()
    }
}

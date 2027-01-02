package com.streamlah

import kotlinx.coroutines.*
import platform.Foundation.*
import kotlin.test.*
import kotlin.time.TimeSource

/** Save as audio with an iPhone's own voice: said into AAC and made an M4A. Where the simulator has no voices there is nothing to try. */
class OwnVoiceTest {
    @Test fun saidIntoAFile() {
        val v = IosVoice(); var out: Result<ByteArray>? = null; val from = TimeSource.Monotonic.markNow(); var who = ""
        val scope = CoroutineScope(Dispatchers.Default)
        scope.launch {
            out = runCatching {
                val all = voicesFor(v.voices(), "en", "en-US"); if (all.isEmpty()) return@runCatching ByteArray(0)
                val usual = v.usual("en"); val id = all.first { it.id == usual }; who = id.name
                val pieces = List(3) { v.record("Paragraph $it. The wind came down from the mountains, and the lanterns of the old town swayed as Lin Feng walked the long road home. ".repeat(3), id.id) }
                spokenFile(pieces, "Chapter 1", "Martial Peak", id.name, 1).also { assertEquals("m4a", it.second) }.first
            }
        }
        // The system tells the main thread: it is kept going.
        while (out == null && from.elapsedNow().inWholeSeconds < 60) NSRunLoop.mainRunLoop.runMode(NSDefaultRunLoopMode, NSDate.dateWithTimeIntervalSinceNow(0.05))
        scope.cancel()
        val b = assertNotNull(out, "nothing in a minute").getOrThrow(); println("OWN iPhone $who: ${b.size} bytes in ${from.elapsedNow().inWholeMilliseconds} ms")
        if (b.isNotEmpty()) { assertTrue(b.size > 40_000, "${b.size}"); NSProcessInfo.processInfo.environment["OUT"]?.let { p -> okio.FileSystem.SYSTEM.write(with(okio.Path) { p.toString().toPath() }) { write(b) } } }
    }
}

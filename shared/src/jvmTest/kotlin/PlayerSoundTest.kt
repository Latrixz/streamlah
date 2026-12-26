package com.streamlah

import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/** A computer's M and wheel: muted, the next show opened is heard, as the level kept is not what M changes. */
class PlayerSoundTest {
    private class Heard(val p: LiveSpeedTest.Paced = LiveSpeedTest.Paced()) : Player by p { var off = false; override fun hush(on: Boolean) { off = on } }
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private var kept = 1f
    private val store = Store(object : Platform by DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope) {
        override val sound get() = kept
        override fun nudgeVolume(by: Float): Float { kept = (kept + by).coerceIn(0f, 1f); return kept }
    }, scope)
    private val level = LevelShown()
    private fun open(p: Heard) = PlayerSound(store, CastAware(p), level)

    @Test fun muteIsThisPlayersAlone() {
        kept = .6f; val one = Heard(); val s = open(one)
        s.mute(); assertTrue(one.off); assertEquals(.6f, kept); assertEquals(0f, level.at)
        val two = Heard(); val next = open(two)
        assertFalse(two.off); next.mute(); next.mute(); assertFalse(two.off); assertEquals(.6f, kept); assertEquals(.6f, level.at)
    }

    @Test fun louderIsHeard() {
        kept = .5f; val one = Heard(); val s = open(one); s.mute()
        s.louder(-.05f); assertTrue(one.off); assertEquals(.5f, kept); assertEquals(0f, level.at)
        s.louder(.05f); assertFalse(one.off); assertEquals(.55f, kept, .001f)
    }

    /** The wheel took the level to nothing: M brings it back, and a show opened so says that it is silent; one that is heard says nothing. */
    @Test fun levelAtNothing() {
        kept = 0f; val s = open(Heard())
        runBlocking { withTimeout(10_000) { s.tellSilent() } }; assertEquals(4, level.times); assertEquals(0f, level.at)
        s.mute(); assertEquals(1f, kept)
        val was = level.times; runBlocking { withTimeout(5_000) { s.tellSilent() } }; assertEquals(was, level.times)
    }
}

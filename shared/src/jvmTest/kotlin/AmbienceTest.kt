package com.streamlah

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import kotlinx.coroutines.*
import kotlin.test.*

/** The sounds behind a novel (Lims, Discord): the mixes, their rising and falling, quieter under a voice, and gone once stopped. */
class AmbienceTest {
    private class Loop : SoundLoop { @Volatile var at = -1f; @Volatile var stopped = false; override fun volume(v: Float) { at = v }; override fun stop() { stopped = true } }
    private val made = LinkedHashMap<NatureSound, MutableList<Loop>>()
    private fun near(a: Float, b: Float) = assertEquals(b, a, .001f)
    private fun run(cannot: NatureSound? = null, body: suspend CoroutineScope.(AmbiencePlayer) -> Unit) = runBlocking {
        val scope = CoroutineScope(coroutineContext + Job())
        body(AmbiencePlayer(scope) { s -> if (s == cannot) null else Loop().also { made.getOrPut(s) { mutableListOf() } += it } }); scope.cancel()
    }
    private suspend fun until(why: String, ok: () -> Boolean) = withTimeoutOrNull(5000) { while (!ok()) delay(10) } ?: fail(why)

    @Test fun mixes() {
        val a = Ambience()
        assertFalse(a.on); assertEquals(Scene.Cosy, a.now)
        val storm = a.with(Scene.Storm); assertTrue(storm.on); assertEquals(mapOf(NatureSound.Thunder to 85, NatureSound.Wind to 45), storm.mix)
        // A sound changed makes it one's own; another scene tried leaves that as it was.
        val own = storm.with(NatureSound.Rain, 30); assertEquals(Scene.Mine, own.now); assertEquals(setOf(NatureSound.Thunder, NatureSound.Wind, NatureSound.Rain), own.mix.keys); assertEquals(30, own.mix[NatureSound.Rain])
        val sea = own.with(Scene.Sea); assertEquals(Scene.Sea, sea.now); assertEquals(own.mix, sea.with(Scene.Mine).mix)
        // The last taken away turns it off; a sound pressed while it is off plays alone.
        val one = a.with(NatureSound.Waves, 60); assertEquals(mapOf(NatureSound.Waves to 60), one.mix); assertFalse(one.with(NatureSound.Waves, null).on)
        assertEquals(mapOf(NatureSound.Brook to 60), storm.copy(on = false).with(NatureSound.Brook, 60).mix)
        // What another version kept: a scene or a sound not known here.
        assertEquals(Scene.Cosy, Ambience(true, "volcano").now); assertEquals(Scene.Cosy, Ambience(true, "mine").now)
        assertEquals(mapOf(NatureSound.Wind to 100), Ambience(true, "mine", mapOf("lava" to 50, "wind" to 400)).mix)
    }

    /** However strong the moving background is set, the words are easy to read on every paper. */
    @Test fun movingLeavesWordsReadable() { for (p in Paper.entries) for (x in Picture.entries) { val most = p.most(listOf(x)); assertTrue(most >= .3f, "$p $x $most"); for (c in p.colours(x)) assertTrue(contrast(androidx.compose.ui.graphics.Color(p.ink), p.under(c, most)) >= 4.5f, "$p $x") } }

    /** The pictures of a mix: the loudest two, thunder and rain one between them; every ready scene has its own. */
    @Test fun picturesOfAMix() {
        assertEquals(listOf(Picture.Fire, Picture.Rain), picturesOf(Scene.Cosy.mix)); assertEquals(listOf(Picture.Rain, Picture.Wind), picturesOf(Scene.Storm.mix))
        assertEquals(listOf(Picture.Rain, Picture.Fire), picturesOf(mapOf(NatureSound.Thunder to 90, NatureSound.Rain to 80, NatureSound.Wind to 20, NatureSound.Fireplace to 40)))
        for (n in NatureSound.entries) assertEquals(1, picturesOf(mapOf(n to 50)).size); assertEquals(emptyList(), picturesOf(emptyMap()))
    }

    @Test fun risesAndFalls() = run { p ->
        p.play(mapOf(NatureSound.Rain to 50, NatureSound.Fireplace to 100)); until("no sound") { made.size == 2 }
        val rain = made.getValue(NatureSound.Rain).single(); val fire = made.getValue(NatureSound.Fireplace).single()
        assertTrue(fire.at < .2f, "began at ${fire.at}")
        until("not risen") { fire.at == 1f }; near(rain.at, .25f)
        p.play(mapOf(NatureSound.Rain to 50, NatureSound.Fireplace to 100), quiet = true); until("not quieter") { fire.at < .34f }; near(fire.at, .33f); near(rain.at, .0825f)
        // One taken away falls and ends; the other plays on, not begun again.
        p.play(mapOf(NatureSound.Rain to 50)); until("fire plays on") { fire.stopped }; assertEquals(0f, fire.at); assertFalse(rain.stopped); until("rain not back") { rain.at == .25f }
        p.stop(); until("rain plays on") { rain.stopped }; assertTrue(p.sounding.isEmpty()); assertEquals(1, made.getValue(NatureSound.Rain).size)
    }

    /** Left and opened again before it had fallen away: the same loop rises again. */
    @Test fun backBeforeItIsGone() = run { p ->
        p.play(mapOf(NatureSound.Wind to 100)); until("not risen") { made[NatureSound.Wind]?.single()?.at == 1f }
        p.stop(); delay(300); p.play(mapOf(NatureSound.Wind to 100)); val w = made.getValue(NatureSound.Wind).single()
        until("not risen again") { w.at == 1f }; assertFalse(w.stopped)
    }

    /** One that can't be played here leaves the others playing; in Settings, what is chosen is heard a while and falls away. */
    @Test fun unplayableAndHeard() = run(cannot = NatureSound.Thunder) { p ->
        p.hear(Scene.Storm.mix); until("no wind") { (made[NatureSound.Wind]?.single()?.at ?: 0f) > .2f }; assertNull(made[NatureSound.Thunder])
        withTimeout(9000) { while (!made.getValue(NatureSound.Wind).single().stopped) delay(20) }
    }

    /** The app put away, where nothing is drawn any more: the sounds fall away all the same, come back with it, and stay under a voice until that ends. */
    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test fun quietOutOfSight() = androidx.compose.ui.test.runComposeUiTest {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val store = Store(DesktopPlatform(java.io.File("/tmp/none"), java.io.File("/tmp/none"), scope), scope)
        runBlocking { store.setPrefs { it.copy(ambience = Ambience().with(NatureSound.Rain, 100)) } }
        val player = AmbiencePlayer(CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))) { s -> Loop().also { made.getOrPut(s) { mutableListOf() } += it } }
        val owner = object : androidx.lifecycle.LifecycleOwner { override val lifecycle = androidx.lifecycle.LifecycleRegistry.createUnsafe(this) }
        owner.lifecycle.currentState = androidx.lifecycle.Lifecycle.State.RESUMED
        var aloud by androidx.compose.runtime.mutableStateOf(false)
        setContent { androidx.compose.runtime.CompositionLocalProvider(androidx.lifecycle.compose.LocalLifecycleOwner provides owner) { PlaysAmbience(store, player) { aloud } } }
        fun wait(why: String, ok: () -> Boolean) { val end = System.currentTimeMillis() + 5000; while (!ok()) { if (System.currentTimeMillis() > end) fail(why); Thread.sleep(20) } }
        fun rain() = made[NatureSound.Rain]?.lastOrNull()
        waitForIdle(); wait("no rain") { rain()?.at == 1f }
        // From here on no frame is drawn.
        mainClock.autoAdvance = false
        owner.lifecycle.currentState = androidx.lifecycle.Lifecycle.State.CREATED; wait("it rains on, out of sight") { rain()!!.stopped }
        owner.lifecycle.currentState = androidx.lifecycle.Lifecycle.State.RESUMED; wait("not back") { rain()!!.at == 1f && !rain()!!.stopped }
        aloud = true; androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications(); wait("not under the voice") { rain()!!.at < .34f }
        owner.lifecycle.currentState = androidx.lifecycle.Lifecycle.State.CREATED; Thread.sleep(600); assertFalse(rain()!!.stopped, "gone under a voice")
        aloud = false; androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications(); wait("it rains on after the voice") { rain()!!.stopped }
        scope.cancel()
    }

    @Test fun everySoundIsHere() = runBlocking<Unit> { for (s in NatureSound.entries) assertTrue(com.streamlah.res.Res.readBytes("files/ambience/${s.key}.m4a").size in 100_000..900_000, s.key) }

    /** The computer's own loops, on the real mpv, too quiet to hear: AMBIENCE_LIVE=1. */
    @Test fun live() { if (System.getenv("AMBIENCE_LIVE") == null) return; System.setProperty("streamlah.native", java.io.File("../desktopApp/native/macos").canonicalPath); runBlocking {
        val scope = CoroutineScope(coroutineContext + Job()); val opened = ArrayList<SoundLoop?>()
        val p = AmbiencePlayer(scope) { s -> desktopLoop(s.key, com.streamlah.res.Res.readBytes("files/ambience/${s.key}.m4a")).also { opened += it } }
        val all = NatureSound.entries.associateWith { 5 }
        val t = System.currentTimeMillis(); p.play(all); until("not all open") { p.sounding.size == all.size }; println("live: ${opened.size} loops open in ${System.currentTimeMillis() - t} ms"); assertTrue(opened.none { it == null })
        delay(1500); p.stop(); until("some play on") { p.sounding.isEmpty() }; delay(500); scope.cancel()
    } }
}

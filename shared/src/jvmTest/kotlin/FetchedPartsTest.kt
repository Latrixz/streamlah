package com.streamlah

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/** What Android's app no longer carries (the torrent engine, a novel's sounds): fetched once it is needed, said meanwhile, and nothing else held up. */
class FetchedPartsTest {
    private class Pack(var wrong: String? = null, val gate: CompletableDeferred<Unit> = CompletableDeferred()) : FetchedPart {
        override var here by mutableStateOf(false); override val megabytes = 6
        override var progress by mutableStateOf<Float?>(null); var asked = 0
        override suspend fun get(): String? { asked++; progress = .42f; gate.await(); progress = null; if (wrong == null) here = true; return wrong }
    }
    private class Sounds : SoundFiles {
        val have = HashSet<String>(); val asked = ArrayList<String>(); var online = true
        override fun here(key: String) = key in have
        override suspend fun get(key: String): Boolean { asked += key; if (online) have += key; return online }
        override suspend fun bytes(key: String) = ByteArray(0)
    }
    private val real = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), CoroutineScope(SupervisorJob()))
    private fun with(p: Pack? = null, s: Sounds? = null) = object : Platform by real {
        var started = 0
        override val torrents get() = true
        override val torrentPack get() = p; override val soundFiles get() = s
        // Started without its engine it would fail: null then, as Android's.
        override suspend fun torrentServer(): TorrentServer? { started++; if (p != null) assertTrue(p.here, "started before the engine was here"); return null }
    }
    private suspend fun until(why: String, ok: () -> Boolean) = withTimeoutOrNull(5000) { while (!ok()) delay(10) } ?: fail(why)
    private val magnet = Stream("x", "magnet:?xt=urn:btih:0123456789012345678901234567890123456789", 0, TORRENT, emptyMap(), false)

    /** A torrent played before its engine is here: how far it is, then on to the server. */
    @Test fun torrentWaitsForItsEngine() = runBlocking<Unit> {
        val pack = Pack(); val p = with(pack); val t = Torrents(p, { Keys() }) { true }
        val end = async(Dispatchers.Default) { runCatching { t.playable(magnet) } }
        until("not said: ${t.doing}") { t.doing?.contains("42") == true }; assertEquals(0, p.started)
        pack.gate.complete(Unit)
        // The server here is none: its own fault, not the engine's.
        assertEquals(tr("The torrent server didn't start"), end.await().exceptionOrNull()?.message); assertEquals(1, p.started); assertNull(t.doing)
        // Here now: not asked for again.
        runCatching { t.playable(magnet) }; assertEquals(1, pack.asked)
    }

    /** It didn't come: what went wrong is what is said, and the server isn't tried. */
    @Test fun engineDidNotCome() = runBlocking<Unit> {
        val p = with(Pack("no way", CompletableDeferred(Unit))); val t = Torrents(p, { Keys() }) { true }
        assertEquals("no way", assertFailsWith<EngineError> { t.playable(magnet) }.message); assertEquals(0, p.started); assertNull(t.doing)
        // Peers off: nothing is downloaded for a torrent that can't play.
        val off = Pack(); assertFails { Torrents(with(off), { Keys() }) { false }.playable(magnet) }; assertEquals(0, off.asked)
    }

    /** Fetched as it is turned on (here, by sync or before the update), and nothing for who uses neither. */
    @Test fun fetchedBeforeItIsAskedFor() = runBlocking<Unit> {
        val pack = Pack(gate = CompletableDeferred(Unit)); val s = Sounds(); var prefs by mutableStateOf(Prefs())
        val scope = CoroutineScope(Dispatchers.Default + Job()); scope.fetchParts(with(pack, s)) { prefs }
        delay(300); assertEquals(0, pack.asked); assertTrue(s.asked.isEmpty())
        prefs = prefs.copy(torrents = true); Snapshot.sendApplyNotifications(); until("engine not fetched") { pack.here }
        prefs = prefs.copy(ambience = Ambience().with(Scene.Sea)); Snapshot.sendApplyNotifications(); until("sounds not fetched") { s.have == setOf("waves", "wind") }
        delay(200); assertEquals(1, pack.asked); assertEquals(2, s.asked.size); scope.cancel()
    }

    /** Streamlah TV has no novels: their sounds aren't fetched there, on though they are for the person's phone. */
    @Test fun noSoundsOnStreamlahTv() = runBlocking<Unit> {
        val s = Sounds(); val scope = CoroutineScope(Dispatchers.Default + Job())
        try { Lite.on = true; scope.fetchParts(with(null, s)) { Prefs(ambience = Ambience().with(Scene.Sea)) }; delay(400); assertTrue(s.asked.isEmpty()) } finally { Lite.on = false; scope.cancel() }
    }

    private class Loop : SoundLoop { @Volatile var at = -1f; @Volatile var stopped = false; override fun volume(v: Float) { at = v }; override fun stop() { stopped = true } }

    /** One sound still downloading: the other plays, and is stopped at once, all the same; it joins in as it comes. */
    @Test fun othersPlayMeanwhile() = runBlocking<Unit> {
        val scope = CoroutineScope(coroutineContext + Job()); val here = hashSetOf(NatureSound.Rain); val made = HashMap<NatureSound, Loop>(); val gate = CompletableDeferred<Unit>(); var asked = 0
        val p = AmbiencePlayer(scope, SoundsToGet({ it in here }, { asked++; gate.await(); here += it; true }) { fail("said to have failed") }) { s -> Loop().also { made[s] = it } }
        val mix = mapOf(NatureSound.Rain to 100, NatureSound.Fireplace to 100)
        p.play(mix); until("no rain") { made[NatureSound.Rain]?.at == 1f }; assertNull(made[NatureSound.Fireplace])
        p.stop(); until("rain plays on") { made[NatureSound.Rain]!!.stopped }
        p.play(mix); gate.complete(Unit); until("the fire didn't join") { made[NatureSound.Fireplace]?.at == 1f }; assertEquals(1, asked)
        scope.cancel()
    }

    /** Offline: said once, and nothing is opened for it; let go while it downloads, it doesn't play later. */
    @Test fun soundDidNotCome() = runBlocking<Unit> {
        val scope = CoroutineScope(coroutineContext + Job()); var said = 0; val made = ArrayList<NatureSound>(); val here = HashSet<NatureSound>(); val gate = CompletableDeferred<Unit>()
        AmbiencePlayer(scope, SoundsToGet({ false }, { false }) { said++ }) { s -> made += s; Loop() }.play(mapOf(NatureSound.Wind to 50)); until("not said") { said == 1 }; delay(200); assertEquals(1, said); assertTrue(made.isEmpty())
        val p = AmbiencePlayer(scope, SoundsToGet({ it in here }, { gate.await(); here += it; true }) {}) { s -> made += s; Loop() }
        p.play(mapOf(NatureSound.Brook to 50)); delay(100); p.stop(); gate.complete(Unit); delay(300); assertTrue(made.isEmpty()); scope.cancel()
    }
}

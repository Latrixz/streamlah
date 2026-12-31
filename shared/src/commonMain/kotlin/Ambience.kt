package com.streamlah

import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.*
import kotlinx.serialization.Serializable

/** The sounds a novel can be read to (Lims, Discord): each a recording that loops without a seam (files/ambience, SOURCES.md). */
enum class NatureSound(val key: String, val word: String) {
    Rain("rain", "Rain"), Thunder("thunder", "Thunder"), Fireplace("fireplace", "Fireplace"), Waves("waves", "Waves"), Forest("forest", "Forest"), Wind("wind", "Wind"), Brook("brook", "Brook");
    val label get() = tr(word)
    internal val icon: ImageVector get() = when (this) { Rain -> Icons.rain; Thunder -> Icons.thunder; Fireplace -> Icons.fire; Waves -> Icons.waves; Forest -> Icons.tree; Wind -> Icons.wind; Brook -> Icons.brook }
    internal val hue: Color get() = when (this) { Rain -> Hue.blue; Thunder -> Hue.violet; Fireplace -> Hue.orange; Waves -> Hue.teal; Forest -> Hue.green; Wind -> Hue.slate; Brook -> Hue.blue }
    companion object { fun of(key: String) = entries.firstOrNull { it.key == key } }
}

/** Sounds set together, each at its volume (percent). [Mine]: the person's own mix ([Ambience.mine]). */
enum class Scene(val key: String, val word: String, val mix: Map<NatureSound, Int>, internal val from: Long, internal val to: Long) {
    Mine("mine", "My mix", emptyMap(), 0xFF6B55B8, 0xFF221B3D),
    Cosy("cosy", "Cosy evening", mapOf(NatureSound.Rain to 35, NatureSound.Fireplace to 80), 0xFFB4532A, 0xFF3A1D1A),
    Storm("storm", "Storm", mapOf(NatureSound.Thunder to 85, NatureSound.Wind to 45), 0xFF4A5B86, 0xFF171C2E),
    ForestBrook("brook", "Forest by a brook", mapOf(NatureSound.Forest to 70, NatureSound.Brook to 50), 0xFF2F7A54, 0xFF12291F),
    Sea("sea", "Sea breeze", mapOf(NatureSound.Waves to 70, NatureSound.Wind to 30), 0xFF1E7F8C, 0xFF10282F),
    RainyForest("rainforest", "Rain in the forest", mapOf(NatureSound.Rain to 60, NatureSound.Forest to 40), 0xFF3F6B6E, 0xFF14231F);
    val label get() = tr(word)
    internal val icon: ImageVector get() = when (this) { Mine -> Icons.options; Cosy -> Icons.fire; Storm -> Icons.thunder; ForestBrook -> Icons.tree; Sea -> Icons.waves; RainyForest -> Icons.rain }
    companion object { fun of(key: String) = entries.firstOrNull { it.key == key } ?: Cosy }
}

/** Sounds behind a novel: on or off, the scene chosen, and the person's own mix (a sound's key and its volume), kept while others are tried. */
@Serializable @Immutable
data class Ambience(val on: Boolean = false, val scene: String = Scene.Cosy.key, val mine: Map<String, Int> = emptyMap(),
    /** The scene drawn behind the words as well, moving, and how strong it is (percent of what still leaves them easy to read). */
    val moving: Boolean = false, val strength: Int = 70,
    /** Nothing to do with sounds: the room after each of a novel's paragraphs ([Prefs.bookGap]). Here as Prefs has no room for a field of its own, and this goes wherever a novel's settings do. */
    val gap: Int = 9,
    /** Nor this, and here for the same reason: the time and the battery at the bottom of a novel ([ReadClock]). */
    val clock: ReadClock = ReadClock(),
    /** Nor this: a novel's letters ([BookLetters.key]), "" the serif or plain of [Prefs.bookSerif]. */
    val letters: String = "",
    /** Nor this: how a novel's page goes over to the next, page by page. */
    val turn: PageTurn = PageTurn.Curl) {
    /** The scene that plays: one that isn't known here, or a mix of the person's own with nothing in it, is the first ready one. */
    val now get() = Scene.of(scene).let { if (it == Scene.Mine && own.isEmpty()) Scene.Cosy else it }
    val own: Map<NatureSound, Int> get() = mine.entries.mapNotNull { (k, v) -> NatureSound.of(k)?.let { it to v.coerceIn(5, 100) } }.sortedBy { it.first }.toMap()
    val mix get() = if (now == Scene.Mine) own else now.mix
    fun with(s: Scene) = copy(on = true, scene = s.key)
    /** [s] at [volume], or taken away (null): from then on it is the person's own mix. With none left, it is off, the mix as it was. */
    fun with(s: NatureSound, volume: Int?): Ambience {
        val base = if (on || volume != null && s in mix) mix else emptyMap()
        val then = if (volume == null) base - s else base + (s to volume.coerceIn(5, 100))
        return if (then.isEmpty()) copy(on = false) else copy(on = true, scene = Scene.Mine.key, mine = then.mapKeys { it.key.key })
    }
}

/** One recording played over and over without a gap, beside whatever else plays: it takes no sound from music, and no system's controls. */
interface SoundLoop {
    /** 0 to 1. */
    fun volume(v: Float)
    fun stop()
}

/** Sounds the app doesn't carry: whether one is [here], how it is got (false: it didn't come), and what is said then. */
class SoundsToGet(val here: (NatureSound) -> Boolean, val get: suspend (NatureSound) -> Boolean, val failed: () -> Unit)

/**
 * Plays a mix, each sound rising to its volume and falling away over about a second and a half; [quiet], under a voice, at a third.
 * All of it on one thread at a time ([scope]'s, the app's own). [open] makes a sound's loop, silent, or null where it can't be played.
 * One that isn't here yet ([get]) is downloaded beside the others, which play on meanwhile, and joins in as it comes.
 */
class AmbiencePlayer(private val scope: CoroutineScope, private val get: SoundsToGet? = null, private val open: suspend (NatureSound) -> SoundLoop?) {
    private class Voice(val loop: SoundLoop) { var at = 0f }
    private val voices = LinkedHashMap<NatureSound, Voice>()
    private val dumb = HashSet<NatureSound>()
    private var want: Map<NatureSound, Float> = emptyMap()
    private var job: Job? = null
    private var trial: Job? = null
    val sounding: Set<NatureSound> get() = voices.keys

    fun play(mix: Map<NatureSound, Int>, quiet: Boolean = false) { trial?.cancel(); trial = null; set(mix, quiet) }
    fun stop() = play(emptyMap())
    /** Heard for a few seconds, as it is chosen in Settings. */
    fun hear(mix: Map<NatureSound, Int>) { trial?.cancel(); set(mix, false); trial = scope.launch { withTimeoutOrNull(COMING) { while (mix.keys.any(::away)) delay(TICK) }; delay(HEARD); set(emptyMap(), false) } }

    private fun set(mix: Map<NatureSound, Int>, quiet: Boolean) {
        want = mix.mapValues { gain(it.value) * if (quiet) UNDER else 1f }
        if (job?.isActive != true) job = scope.launch { settle() }
    }

    private fun away(s: NatureSound) = get?.here?.invoke(s) == false
    private val coming = HashSet<NatureSound>()
    /** Downloaded while it is wanted, tried again now and then; what went wrong is said once. */
    private fun fetch(s: NatureSound, g: SoundsToGet) {
        if (!coming.add(s)) return
        scope.launch {
            var said = false
            try { while (s in want && away(s)) if (!g.get(s)) { if (!said) { said = true; g.failed() }; delay(AGAIN) } }
            finally { coming -= s }
            if (s in want && job?.isActive != true) job = scope.launch { settle() }
        }
    }

    private suspend fun settle() {
        while (true) {
            for (s in want.keys.toList()) if (away(s)) fetch(s, get!!) else if (s !in voices && s !in dumb) {
                val l = try { open(s) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
                if (l == null) dumb += s else { l.volume(0f); voices[s] = Voice(l) }
            }
            var moving = false
            val all = voices.entries.iterator()
            while (all.hasNext()) {
                val (s, v) = all.next(); val to = want[s] ?: 0f
                if (v.at != to) { v.at = if (v.at < to) minOf(to, v.at + STEP) else maxOf(to, v.at - STEP); v.loop.volume(v.at) }
                if (v.at != to) moving = true else if (s !in want) { v.loop.stop(); all.remove() }
            }
            if (!moving && want.keys.all { it in voices || it in dumb || away(it) }) return
            delay(TICK)
        }
    }

    companion object {
        internal const val TICK = 40L; internal const val STEP = .028f; internal const val UNDER = .33f; internal const val HEARD = 6000L
        /** How long one tried in Settings is waited for, and how long after a download failed it is tried again. */
        private const val COMING = 60_000L; private const val AGAIN = 20_000L
        /** Percent as the ear hears it: half way sounds half as loud. */
        fun gain(percent: Int) = (percent.coerceIn(0, 100) / 100f).let { it * it }
    }
}

/**
 * The novel reader's: what is chosen plays while a novel is open, quieter while it is read [aloud], and falls away as the reader is left
 * or the app is out of sight (unless it is still being read aloud).
 * Told to the player at once, not at the next drawing of the page: out of sight none is drawn, and the sounds played on (the owner, iPhone).
 */
@Composable
internal fun PlaysAmbience(store: Store, player: AmbiencePlayer = store.ambience, aloud: () -> Boolean) {
    val life = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    val voice by rememberUpdatedState(aloud)
    DisposableEffect(life, player) {
        val seen = mutableStateOf(life.currentState.isAtLeast(Lifecycle.State.STARTED))
        fun now() { val a = store.prefs.ambience; val read = voice(); player.play(if (a.on && (seen.value || read)) a.mix else emptyMap(), read) }
        val o = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_STOP) { seen.value = false; now() } else if (e == Lifecycle.Event.ON_START) { seen.value = true; now() } }
        life.addObserver(o)
        // The app's own scope, which goes on out of sight: a voice that ends there takes the sounds with it.
        val watch = store.scope.launch { snapshotFlow { Triple(store.prefs.ambience, seen.value, voice()) }.collect { now() } }
        onDispose { watch.cancel(); life.removeObserver(o); player.stop() }
    }
}

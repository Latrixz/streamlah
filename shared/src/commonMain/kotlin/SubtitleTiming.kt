package com.streamlah

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.concurrent.Volatile
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong
import kotlin.math.sqrt

/*
 * Subtitles timed by speech: where a video's people speak is heard in its sound (loudness in speech's band, a hundred times a
 * second), and the subtitle's lines are moved, all together, to where they best fall on it. As ffsubsync does, by how well the
 * two agree at each shift: the shift where they agree far better than anywhere else is taken, and none where no shift stands out.
 */

/** A line's time in a subtitle file. */
data class Said(val fromMs: Long, val toMs: Long)

/** The times of a subtitle file's lines (SubRip, WebVTT, SSA/ASS, TTML); empty where it is none of them. Drawings and empty lines left out. */
fun saidIn(text: String): List<Said> {
    val out = ArrayList<Said>()
    val kind = subtitleKind(text)
    if (kind == "ssa") {
        // Its Format line says where Start and End are; Dialogue: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text.
        val format = Regex("(?m)^Format:\\s*(.*)$").findAll(text).map { it.groupValues[1].split(',').map { f -> f.trim().lowercase() } }.firstOrNull { "start" in it && "text" in it }
        val start = format?.indexOf("start") ?: 1; val end = format?.indexOf("end") ?: 2; val words = format?.indexOf("text") ?: 9
        for (line in text.lineSequence()) {
            if (!line.startsWith("Dialogue:")) continue
            val f = line.removePrefix("Dialogue:").split(',', limit = words + 1)
            if (f.size <= words) continue
            val said = f[words]
            if (Regex("\\\\p[1-9]").containsMatchIn(said) || said.replace(Regex("\\{[^}]*\\}"), "").isBlank()) continue
            val a = clock(f[start].trim()) ?: continue; val b = clock(f[end].trim()) ?: continue
            if (b > a) out += Said(a, b)
        }
    } else if (kind == "ttml") {
        Regex("<p\\b[^>]*?\\bbegin=\"([^\"]+)\"[^>]*?\\bend=\"([^\"]+)\"").findAll(text).forEach { m ->
            val a = clock(m.groupValues[1]); val b = clock(m.groupValues[2])
            if (a != null && b != null && b > a) out += Said(a, b)
        }
    } else {
        // SubRip and WebVTT: "00:00:23,000 --> 00:00:24,500", hours left out in WebVTT's short form; then the words, up to a blank line.
        val time = Regex("((?:\\d+:)?\\d{1,2}:\\d{2}[.,]\\d{1,3})\\s*-->\\s*((?:\\d+:)?\\d{1,2}:\\d{2}[.,]\\d{1,3})")
        val lines = text.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        var i = 0
        while (i < lines.size) {
            val m = time.find(lines[i])
            i++
            if (m == null) continue
            var words = false
            while (i < lines.size && lines[i].isNotBlank()) { if (lines[i].replace(Regex("<[^>]*>|\\{[^}]*\\}"), "").isNotBlank()) words = true; i++ }
            val a = clock(m.groupValues[1]) ?: continue; val b = clock(m.groupValues[2]) ?: continue
            if (words && b > a) out += Said(a, b)
        }
    }
    return out.sortedBy { it.fromMs }
}

/** "1:02:03.45", "02:03,450", "3.5s", "1500ms" as milliseconds. */
private fun clock(t: String): Long? {
    val s = t.trim()
    if (s.endsWith("ms")) return s.dropLast(2).toDoubleOrNull()?.toLong()
    if (s.endsWith("s") && ':' !in s) return s.dropLast(1).toDoubleOrNull()?.let { (it * 1000).toLong() }
    val parts = s.replace(',', '.').split(':')
    if (parts.size !in 2..3) return null
    val h = if (parts.size == 3) parts[0].toLongOrNull() ?: return null else 0
    val m = parts[parts.size - 2].toLongOrNull() ?: return null
    val sec = parts.last().toDoubleOrNull() ?: return null
    return (h * 3600 + m * 60) * 1000 + (sec * 1000 + .5).toLong()
}

/**
 * What was heard of a video's sound, by its moments: in each hundredth of a second, how loud it was in speech's band (decibels);
 * NaN where nothing was heard. Written by one thread (the player's sound, or a reader of it), read by another.
 */
class Heard {
    private val minutes = arrayOfNulls<FloatArray>(MINUTES)
    /** Hundredths heard, all told. */
    @Volatile var count = 0; private set
    /** Changes as more is heard. */
    @Volatile var heardTo = 0L; private set

    fun level(bin: Int): Float {
        if (bin < 0) return Float.NaN
        val m = minutes.getOrNull(bin / PER_MINUTE) ?: return Float.NaN
        return m[bin % PER_MINUTE]
    }
    fun put(bin: Int, db: Float) {
        if (bin < 0 || bin / PER_MINUTE >= MINUTES) return
        val m = minutes[bin / PER_MINUTE] ?: FloatArray(PER_MINUTE) { Float.NaN }.also { minutes[bin / PER_MINUTE] = it }
        if (m[bin % PER_MINUTE].isNaN()) count++
        m[bin % PER_MINUTE] = db
        heardTo = bin * 10L
    }
    /** How many hundredths from [fromMs] to [toMs] were heard. */
    fun heardIn(fromMs: Long, toMs: Long): Int { var n = 0; for (b in (fromMs / 10).toInt() until (toMs / 10).toInt()) if (!level(b).isNaN()) n++; return n }
    /** Where, from [fromMs] on, the first hundredth not yet heard is; [toMs] if all was. */
    fun gapFrom(fromMs: Long, toMs: Long): Long { var b = (fromMs / 10).toInt(); val end = (toMs / 10).toInt(); while (b < end && !level(b).isNaN()) b++; return b * 10L }
    fun clear() { minutes.fill(null); count = 0 }

    companion object { const val PER_MINUTE = 6000; const val MINUTES = 12 * 60 }
}

/**
 * Hears sound as it comes, in pieces of any size, and puts its loudness in speech's band into [into]. Speech's band: what is under
 * 200 Hz and over 3.4 kHz taken away (two filters each way), so music's bass and cymbals count for less.
 */
class Ear(private val into: Heard) {
    private var rate = 0
    /** The next sample's moment, in microseconds; -1 before any. */
    private var nextUs = -1L
    private val hp = Biquad(); private val hp2 = Biquad(); private val lp = Biquad(); private val lp2 = Biquad()
    private var sum = 0.0; private var n = 0; private var bin = -1

    private fun ready(sampleRate: Int) {
        if (sampleRate == rate) return
        rate = sampleRate
        hp.highPass(200.0, sampleRate); hp2.highPass(200.0, sampleRate); lp.lowPass(3400.0, sampleRate); lp2.lowPass(3400.0, sampleRate)
        reset()
    }
    /** Where the sound jumps (a seek, another stream): what was being summed is let go. */
    fun reset() { hp.clear(); hp2.clear(); lp.clear(); lp2.clear(); sum = 0.0; n = 0; bin = -1; nextUs = -1 }

    /**
     * [count] samples (one channel's, already as one) from [atUs], each between -1 and 1. Where [atUs] isn't where the last
     * piece ended (by more than 20 ms), the sound jumped.
     */
    fun hear(samples: FloatArray, count: Int, sampleRate: Int, atUs: Long) {
        ready(sampleRate)
        if (nextUs >= 0 && abs(atUs - nextUs) > 20_000) reset()
        val step = 1_000_000.0 / sampleRate
        for (i in 0 until count) {
            val t = atUs + (i * step).toLong()
            val b = (t / 10_000).toInt()
            if (b != bin) { flush(); bin = b }
            val y = lp2.go(lp.go(hp2.go(hp.go(samples[i].toDouble()))))
            sum += y * y; n++
        }
        nextUs = atUs + (count * step).toLong()
    }
    private fun flush() {
        // A hundredth that is mostly there counts: the first after a jump may be cut short.
        if (bin >= 0 && n > rate / 400) into.put(bin, (10 * log10(sum / n + 1e-10)).toFloat())
        sum = 0.0; n = 0
    }
    /** 16-bit samples, [channels] of them interleaved: speech is in the middle channel where there are 5.1 (its third), else all together. */
    fun hear16(pcm: ShortArray, frames: Int, channels: Int, sampleRate: Int, atUs: Long) {
        val mono = buffer(frames)
        for (f in 0 until frames) mono[f] = one(channels) { pcm[f * channels + it] / 32768f }
        hear(mono, frames, sampleRate, atUs)
    }
    fun hearFloat(pcm: FloatArray, frames: Int, channels: Int, sampleRate: Int, atUs: Long) {
        val mono = buffer(frames)
        for (f in 0 until frames) mono[f] = one(channels) { pcm[f * channels + it] }
        hear(mono, frames, sampleRate, atUs)
    }
    private inline fun one(channels: Int, sample: (Int) -> Float): Float =
        if (channels >= 6) sample(2) else { var s = 0f; for (c in 0 until channels) s += sample(c); s / channels }
    private var scratch = FloatArray(0)
    private fun buffer(n: Int): FloatArray { if (scratch.size < n) scratch = FloatArray(n); return scratch }
}

/** One filter of two poles (RBJ's cookbook), Q of 0.707. */
private class Biquad {
    private var b0 = 1.0; private var b1 = 0.0; private var b2 = 0.0; private var a1 = 0.0; private var a2 = 0.0
    private var x1 = 0.0; private var x2 = 0.0; private var y1 = 0.0; private var y2 = 0.0
    private fun set(f: Double, rate: Int, high: Boolean) {
        val w = 2 * kotlin.math.PI * min(f, rate * .45) / rate; val cos = kotlin.math.cos(w); val alpha = kotlin.math.sin(w) / (2 * .7071)
        val a0 = 1 + alpha
        if (high) { b0 = (1 + cos) / 2 / a0; b1 = -(1 + cos) / a0 } else { b0 = (1 - cos) / 2 / a0; b1 = (1 - cos) / a0 }
        b2 = b0; a1 = -2 * cos / a0; a2 = (1 - alpha) / a0
    }
    fun highPass(f: Double, rate: Int) = set(f, rate, true)
    fun lowPass(f: Double, rate: Int) = set(f, rate, false)
    fun clear() { x1 = 0.0; x2 = 0.0; y1 = 0.0; y2 = 0.0 }
    fun go(x: Double): Double { val y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2; x2 = x1; x1 = x; y2 = y1; y1 = y; return y }
}

/** What timing the lines were found to have: [delayMs] to set (later is positive); [sure], how far it stands out (6 and over is taken). */
/**
 * [delayMs]: the delay at the video's start; [speed]: how much faster the video runs than the lines were timed for (25 frames a
 * second against 23.976: 1.0427), so the delay at a moment is [at] it.
 */
data class Timing(val delayMs: Long, val sure: Double, val speed: Double = 1.0) {
    fun at(positionMs: Long) = delayMs + drift(speed, positionMs)
}

/** How much later than at the start a line must be shown at [positionMs] where its video runs [speed] times faster than it was timed for. */
fun drift(speed: Double, positionMs: Long): Long = if (speed == 1.0) 0 else (positionMs * (1 - 1 / speed)).roundToLong()

object Timer {
    /** How far lines are looked for either way. */
    const val MOST_MS = 60_000L
    /** How much speech's band must have been heard for a timing to be found, and how many lines must fall in it. */
    const val ENOUGH_MS = 60_000L
    const val ENOUGH_LINES = 15
    const val SURE = 6.0
    /**
     * The speeds a subtitle may be timed for against its video, as ffsubsync tries: the same, then 25 frames a second against
     * 23.976 and 24 (a dub or a European release), and 24 against 23.976, each way.
     */
    val SPEEDS = listOf(1.0, 25 / 23.976, 23.976 / 25, 25 / 24.0, 24 / 25.0, 24 / 23.976, 23.976 / 24)

    /** Whether what was heard from [fromMs] to [toMs] is enough to time [lines] by. */
    fun enough(heard: Heard, lines: List<Said>, fromMs: Long, toMs: Long) =
        heard.heardIn(fromMs, toMs) * 10L >= ENOUGH_MS && lines.count { it.toMs > fromMs - MOST_MS && it.fromMs < toMs + MOST_MS } >= ENOUGH_LINES

    /** How well lines fall on the speech at each shift, coarsely; and how much better the best does than the rest. */
    private class Fit(val speed: Double, val s: FloatArray, val best: Int, val sure: Double, val ahead: Double)

    /**
     * The delay (and speed) at which [lines] best fall on the speech heard from [fromMs] to [toMs]; null where none stands out
     * well enough (too little speech, music all through, or the subtitle of another video). A speed other than the same is taken
     * only where it does clearly better than the same: a subtitle that is right stays so. [speeds]: those tried.
     */
    fun time(heard: Heard, lines: List<Said>, fromMs: Long, toMs: Long, most: Long = MOST_MS, least: Double = SURE, speeds: List<Double> = SPEEDS): Timing? {
        if (!enough(heard, lines, fromMs, toMs)) return null
        val from = (fromMs / 10).toInt(); val n = ((toMs - fromMs) / 10).toInt()
        if (n <= 0) return null
        val x = speech(heard, from, n) ?: return null
        val reach = (most / 10).toInt()
        val coarse = 10
        val xc = squeeze(x, coarse)
        fun fit(speed: Double): Fit? {
            // The lines from as far back to as far on as they may be moved: s[k] is the line at bin from - reach + k. At another
            // speed each line is where it falls when the video runs so much faster.
            val s = FloatArray(n + 2 * reach)
            val base = from - reach
            for (l in lines) {
                val a = max((l.fromMs * speed / 10).toInt() - base, 0); val b = min((l.toMs * speed / 10).toInt() - base, s.size)
                for (k in a until b) s[k] = 1f
            }
            // Coarsely first, in tenths of a second.
            val sc = squeeze(s, coarse)
            val shifts = 2 * reach / coarse + 1
            val score = DoubleArray(shifts)
            // A delay d puts the line at t at t + d: heard bin i meets the line at i - d, s index i - d + reach.
            for (k in 0 until shifts) {
                val d = k - reach / coarse
                var acc = 0.0
                for (i in xc.indices) { val j = i - d + reach / coarse; if (j in sc.indices) acc += xc[i] * sc[j] }
                score[k] = acc
            }
            val best = score.indices.maxBy { score[it] }
            val sorted = score.sortedArray()
            val median = sorted[shifts / 2]
            val spread = sorted.map { abs(it - median) }.sorted()[shifts / 2] * 1.4826
            if (spread <= 0) return null
            // The best of all the rest, more than a second and a half away: a timing must stand out from that too.
            val apart = 15
            val second = score.indices.filter { abs(it - best) > apart }.maxOfOrNull { score[it] } ?: median
            return Fit(speed, s, best, (score[best] - median) / spread, (score[best] - median) / max(second - median, 1e-9))
        }
        val same = fit(1.0)
        val other = speeds.filter { it != 1.0 }.mapNotNull { fit(it) }.maxByOrNull { it.sure }
        // Another speed must stand out from the same by a fifth, and the same must not already be sure: a film whose lines drift
        // stands at the same speed only where it is near the start.
        val f = if (other != null && (same == null || other.sure > same.sure * 1.2 + 1 && other.sure > least)) other else same ?: return null
        val apartEnough = if (least > 0) 1.15 else 0.0
        if (f.sure < least || f.ahead < apartEnough) return null
        // Finer, within a tenth either side: the delay, and how well the lines fall there.
        fun finer(f: Fit): Pair<Int, Double> {
            val s = f.s
            val dc = f.best - reach / coarse
            var fine = dc * coarse; var top = Double.NEGATIVE_INFINITY
            for (d in dc * coarse - coarse..dc * coarse + coarse) {
                var acc = 0.0
                for (i in 0 until n) { val j = i - d + reach; if (j in s.indices && s[j] > 0f) acc += x[i] }
                if (acc > top) { top = acc; fine = d }
            }
            return fine to top
        }
        // Speeds a thousandth apart (25 against 24 or 23.976) look alike over a few minutes: the one whose lines fall better.
        val (g, at) = (listOf(f) + (if (f.speed == 1.0) emptyList() else speeds.filter { it != f.speed && it != 1.0 && abs(it - f.speed) < .002 }.mapNotNull { fit(it) }))
            .map { it to finer(it) }.maxBy { it.second.second }.let { it.first to it.second.first }
        // The line timed for t shows at t × speed + d: at the start, a delay of d / speed (and so much more as it plays).
        return Timing((at * 10L / g.speed).roundToLong(), f.sure, g.speed)
    }

    /**
     * How much louder than around it each hundredth was (a second and a half either way), so a loud scene counts no more than a
     * quiet one and what is steady (music, rain) counts little; 0 where nothing was heard. Null where nothing was.
     */
    private fun speech(heard: Heard, from: Int, n: Int): FloatArray? {
        val db = FloatArray(n) { heard.level(from + it) }
        val have = BooleanArray(n) { !db[it].isNaN() }
        if (have.none { it }) return null
        // A floor: nothing quieter than the room's own hush (a fifth of the way up what was heard) counts.
        val known = db.filter { !it.isNaN() }.sorted()
        val floor = known[known.size / 5]
        for (i in 0 until n) if (have[i]) db[i] = max(db[i], floor)
        val w = 150
        val sum = DoubleArray(n + 1); val cnt = IntArray(n + 1)
        for (i in 0 until n) { sum[i + 1] = sum[i] + (if (have[i]) db[i] else 0f); cnt[i + 1] = cnt[i] + (if (have[i]) 1 else 0) }
        val out = FloatArray(n)
        for (i in 0 until n) {
            if (!have[i]) continue
            val a = max(0, i - w); val b = min(n, i + w + 1)
            val mean = (sum[b] - sum[a]) / max(1, cnt[b] - cnt[a])
            out[i] = (db[i] - mean).toFloat().coerceIn(-12f, 12f)
        }
        // Each part counted as much as any other: a scale of 1 all through.
        val sd = sqrt(out.fold(0.0) { a, v -> a + v * v } / max(1, have.count { it }))
        if (sd > 0) for (i in 0 until n) out[i] = (out[i] / sd).toFloat()
        return out
    }

    private fun squeeze(a: FloatArray, by: Int): FloatArray = FloatArray((a.size + by - 1) / by) { k -> var s = 0f; for (i in k * by until min(a.size, k * by + by)) s += a[i]; s / by }
}

/** How much faster a subtitle's lines go at [speed] (a video running so much faster than they were timed for): "+4.3%". */
fun paceLabel(speed: Double): String {
    val tenths = ((1 / speed - 1) * 1000).roundToLong()
    return (if (tenths >= 0) "+" else "−") + "${abs(tenths) / 10}.${abs(tenths) % 10}%"
}

/** What a timing by speech that moved the subtitles says it did, in a notice. */
fun movedNotice(t: TimingState.Moved) = if (t.speed == 1.0) tr("Subtitles moved to {1} to match the speech", delayLabel(t.delayMs))
    else tr("Subtitles moved to {1} and their speed changed by {2} to match the speech", delayLabel(t.delayMs), paceLabel(t.speed))

/** What timing by speech has done, for the Subtitles panel to say. */
sealed interface TimingState {
    data object Idle : TimingState
    data object Working : TimingState
    /** Set to [delayMs] (at the start) and [speed]; it was [beforeMs] and [beforeSpeed]. [byItself]: as it played, no button pressed. */
    data class Moved(val delayMs: Long, val beforeMs: Long, val byItself: Boolean, val speed: Double = 1.0, val beforeSpeed: Double = 1.0) : TimingState
    /** Already as the speech is. */
    data object Right : TimingState
    data class Failed(val why: String) : TimingState
}

/**
 * Subtitles timed by speech in a player: Time by speech (the Subtitles panel) reads the sound around where it is and sets the delay;
 * with [Prefs.timeBySpeech] on, it also does so by itself once a subtitle file is on: as it hears the sound play, where the player
 * shares it (Android), else reading a few minutes ahead once (mpv). Never over a delay the person set by hand.
 */
class SpeechTiming(private val player: Player, private val scope: kotlinx.coroutines.CoroutineScope, private val delay: () -> Long, private val apply: (Long) -> Unit) {
    var state by androidx.compose.runtime.mutableStateOf<TimingState>(TimingState.Idle); private set
    /**
     * How much faster the video runs than the subtitle's lines were timed for (1 for the same): its delay grows as it plays, the
     * delay set ([delay]) being the one at the start. Kept through a delay moved by hand; back to 1 with another stream or subtitle.
     */
    var speed by androidx.compose.runtime.mutableStateOf(1.0); private set
    /** The delay the player is given for [base] (the one at the start) where it is now. */
    fun shownDelay(base: Long) = base + drift(speed, player.positionMs)
    /** The delay at the start and the speed, set together. */
    private fun put(delayMs: Long, speed: Double) { this.speed = speed; apply(delayMs); if (speed != 1.0) player.delaySubtitles(shownDelay(delayMs)) }
    /** A subtitle's timing as it was left: [byHand] set by the person, [chosen] that or Time by speech pressed. */
    private class Left(val delayMs: Long, val speed: Double, val byHand: Boolean, val chosen: Boolean)
    /** Each subtitle's timing, for when it is on again: by its track in this stream; and those chosen, by name, for the episode's other streams. */
    private val left = HashMap<String, Left>()
    private val leftByName = HashMap<String, Left>()
    private var episode: String? = null
    private var name: String? = null
    private var chosen = false
    /** The delay and speed before speech first moved this subtitle: what Undo goes back to, however often it was moved since. */
    private var origin: Pair<Long, Double>? = null
    private fun leave() {
        val l = Left(delay(), speed, byHand, byHand || chosen)
        shown?.let { left[it] = l }; name?.let { if (l.chosen) leftByName[it] = l else leftByName.remove(it) }
        shown = null; name = null; origin = null; byHand = false; chosen = false
    }
    private val heard = Heard()
    private val tap = Ear(heard)
    /** The player shares its sound as it plays. */
    private var tapping = false
    /** The lines of the subtitle on, and which it is. */
    private var lines: List<Said>? = null
        set(v) { field = v; canTime = v != null }
    /** A subtitle file is on, whose lines can be timed. */
    var canTime by androidx.compose.runtime.mutableStateOf(false); private set
    private var shown: String? = null
    private var byHand = false
    /** When it was last timed by itself (its position); -1 for not yet. */
    private var timedAt = -1L
    private var aheadDone = false
    private var job: kotlinx.coroutines.Job? = null
    /** The one under way was asked for (Time by speech pressed), so says how it went; else it was by itself, and quiet but for a move. */
    private var asked = false

    /** Another stream opened: what was heard of the last is let go. */
    fun opened() { job?.cancel(); leave(); left.clear(); heard.clear(); tap.reset(); lines = null; timedAt = -1; aheadDone = false; state = TimingState.Idle }
    /** The person set the delay themselves: left as they set it. At 0 the lines are as made, their speed too. */
    fun byHand(ms: Long) { byHand = true; origin = null; job?.cancel(); state = TimingState.Idle; put(ms, if (ms == 0L) 1.0 else speed) }
    /** Back to the lines as they were made, delay and speed; null where they are. */
    val reset: (() -> Unit)? get() = if (delay() == 0L && speed == 1.0) null else ({ byHand(0) })
    /**
     * [id]: the subtitle track now on (null for none), called [label], in [episode]. Its timing is its own: as it was left in this
     * episode, else as made. Another episode's starts anew.
     */
    suspend fun shown(id: String?, label: String?, episode: String) {
        val another = episode != this.episode
        if (id == shown && !another) return
        job?.cancel(); leave()
        if (another) { this.episode = episode; left.clear(); leftByName.clear(); heard.clear(); tap.reset(); put(0, 1.0) }
        shown = id; name = label; lines = null; timedAt = -1; aheadDone = false; state = TimingState.Idle
        // With none on, the delay stays: Subtitle 2 goes by it too.
        if (id == null) return
        val was = left[id] ?: label?.let { leftByName[it] }
        byHand = was?.byHand == true; chosen = was?.chosen == true
        // Said to the player always: one that waited with this episode has a delay of its own.
        put(was?.delayMs ?: 0, was?.speed ?: 1.0)
        // mpv fetches a file only as it is chosen: given a few seconds to come.
        repeat(20) { player.subtitleFile()?.let { t -> if (shown == id) lines = saidIn(t).takeIf { it.isNotEmpty() }; return }; kotlinx.coroutines.delay(500) }
    }

    /** Heard as it plays, and timed by itself where [auto]; until the player goes. */
    suspend fun follow(auto: () -> Boolean): Unit = kotlinx.coroutines.coroutineScope {
        // Timed for another speed: the delay goes on growing (or shrinking) as it plays, twice a second.
        launch { while (true) { kotlinx.coroutines.delay(500); if (speed != 1.0) player.delaySubtitles(shownDelay(delay())) } }
        tapping = player.listen(tap)
        try {
            while (true) {
                kotlinx.coroutines.delay(15_000)
                // Turned off as it reads ahead by itself: it moves nothing any more.
                if (!auto()) { if (!asked) job?.cancel(); continue }
                if (byHand || lines == null || job?.isActive == true || !player.playing) continue
                val at = player.positionMs
                if (tapping) {
                    // Once there is enough, then again every five minutes (a cut or an advert may have moved it on).
                    if (timedAt >= 0 && at - timedAt in 0..300_000) continue
                    val t = timed(lines!!, maxOf(0, at - 480_000), at) ?: continue
                    val first = timedAt < 0
                    timedAt = at
                    if (t.speed != speed || kotlin.math.abs(t.at(at) - shownDelay(delay())) >= (if (first) 250 else 500)) set(t, true)
                } else if (!aheadDone) { aheadDone = true; go(true) }
                // Timed for another speed: speeds a thousandth apart can't be told apart in a few minutes, and a thousandth is
                // 3.6 s in an hour. Read again a quarter of an hour on.
                else if (speed != 1.0 && timedAt >= 0 && at - timedAt > 900_000) go(true)
            }
        } finally { player.listen(null) }
    }

    /** Time by speech, now. */
    fun now() {
        // One begun by itself is already reading ahead: pressed, it says how it goes rather than nothing happening.
        if (job?.isActive == true) { if (!asked) { asked = true; state = TimingState.Working } } else go(false)
    }
    /** Back to the delay before. */
    fun undo() { (state as? TimingState.Moved)?.let { put(it.beforeMs, it.beforeSpeed) }; origin = null; byHand = true; state = TimingState.Idle }

    private fun go(byItself: Boolean) {
        asked = !byItself
        job = scope.launch {
            if (asked) state = TimingState.Working
            val said = lines ?: shown?.let { player.subtitleFile() }?.let(::saidIn)?.takeIf { it.isNotEmpty() }?.also { lines = it }
            if (said == null) { if (asked) state = TimingState.Failed(tr("Only subtitles that come as a file can be timed")); return@launch }
            val at = player.positionMs
            val end = player.durationMs.takeIf { it > 0 } ?: Long.MAX_VALUE
            val from = maxOf(0, at - 480_000)
            // What was heard as it played may do already; else two minutes at a time ahead, up to eight.
            var found = timed(said, from, at)
            val ear = Ear(heard)
            var to = at
            var read = true
            val began = kotlin.time.TimeSource.Monotonic.markNow()
            while (found == null && to < minOf(at + 480_000, end)) {
                val next = minOf(to + 120_000, end)
                val gap = heard.gapFrom(to, next)
                if (gap < next) {
                    // A stream that stalls, or comes too slowly to be of use, is given up rather than listened to for ever.
                    val left = aheadMs - began.elapsedNow().inWholeMilliseconds
                    read = left > 0 && (kotlinx.coroutines.withTimeoutOrNull(minOf(pieceMs, left)) { player.hearAhead(gap, next, ear) } ?: false)
                    if (!read) break
                }
                to = next
                found = timed(said, maxOf(from, to - 600_000), to)
            }
            when {
                found == null -> if (asked) state = TimingState.Failed(if (!read && !tapping) tr("Couldn't read this stream's sound") else tr("No clear match with the speech here. Try where people talk"))
                // Again by itself, it moves them only where they are clearly off (as while it is heard playing: [follow]).
                found.speed == speed && kotlin.math.abs(found.at(at) - shownDelay(delay())) < (if (!asked && timedAt >= 0) 500 else 100) -> { timedAt = at; if (asked) state = TimingState.Right }
                else -> { timedAt = at; set(found, !asked) }
            }
        }
    }
    private suspend fun timed(said: List<Said>, fromMs: Long, toMs: Long) = withContext(Dispatchers.Default) { Timer.time(heard, said, fromMs, toMs) }
    private fun set(t: Timing, byItself: Boolean) {
        val (before, beforeSpeed) = origin ?: (delay() to speed).also { origin = it }
        if (!byItself) chosen = true
        put(t.delayMs, t.speed)
        state = TimingState.Moved(t.delayMs, before, byItself, t.speed, beforeSpeed)
    }
    /** The most two minutes of sound read ahead may take to come, and the most all reading ahead may take. */
    internal var pieceMs = 60_000L
    internal var aheadMs = 150_000L
}

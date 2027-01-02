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
    /**
     * How far a shift must stand out to be taken. Measured on seven films (their own lines made loose, and each other's): another
     * film's lines came to 4 or so at most, their own to 5 in the middle.
     */
    const val SURE = 4.7
    /** And how much more where it moves the lines far, or changes their speed: seldom so, and there are more of these to be wrong in. */
    private const val FAR_MS = 15_000L
    private const val FAR_MORE = .6
    private const val SPEED_MORE = 1.2
    /** The same for a few minutes alone, less than this long. */
    private const val SHORT_MS = 300_000L
    private const val SHORT_MORE = .8
    /** The sound nearest to where it plays is asked first, so much either side of it: an advert or a cut before it moved the lines there. */
    private val NEAREST = listOf(120_000L, 240_000L)
    /**
     * The speeds a subtitle may be timed for against its video, as ffsubsync tries: the same, then 25 frames a second against
     * 23.976 and 24 (a dub or a European release), and 24 against 23.976, each way.
     */
    val SPEEDS = listOf(1.0, 25 / 23.976, 23.976 / 25, 25 / 24.0, 24 / 25.0, 24 / 23.976, 23.976 / 24)

    /** Whether what was heard from [fromMs] to [toMs] is enough to time [lines] by. */
    fun enough(heard: Heard, lines: List<Said>, fromMs: Long, toMs: Long) =
        heard.heardIn(fromMs, toMs) * 10L >= ENOUGH_MS && lines.count { it.toMs > fromMs - MOST_MS && it.fromMs < toMs + MOST_MS } >= ENOUGH_LINES

    /** The shift (in tenths) at which lines fall best on the speech, how far it stands out ([sure]) and against the next best ([ahead]). */
    private class Fit(val speed: Double, val s: FloatArray, val best: Int, val sure: Double, val ahead: Double)

    /**
     * The delay (and speed) at which [lines] best fall on the speech heard from [fromMs] to [toMs], where it plays at [nearMs]: by
     * the sound nearest to it that is sure, else by all of it. Null where none stands out well enough (too little speech, music all
     * through, or the subtitle of another video), or where all together says what the sound nearest speaks against. A speed other
     * than the same is taken only where it does clearly better than the same: a subtitle that is right stays so. [speeds]: those tried.
     */
    fun time(heard: Heard, lines: List<Said>, fromMs: Long, toMs: Long, most: Long = MOST_MS, least: Double = SURE, speeds: List<Double> = SPEEDS, nearMs: Long = toMs): Timing? {
        val near = nearMs.coerceIn(fromMs, toMs)
        for (w in NEAREST) {
            val a = max(fromMs, near - w); val b = min(toMs, near + w)
            if (a > fromMs || b < toMs) within(heard, lines, a, b, most, least, speeds)?.let { return it }
        }
        val all = within(heard, lines, fromMs, toMs, most, least, speeds) ?: return null
        return all.takeIf { least <= 0 || NEAREST.all { w -> val a = max(fromMs, near - w); val b = min(toMs, near + w); a <= fromMs && b >= toMs || agrees(heard, lines, a, b, it) } }
    }

    private fun within(heard: Heard, lines: List<Said>, fromMs: Long, toMs: Long, most: Long, least: Double, speeds: List<Double>): Timing? {
        if (!enough(heard, lines, fromMs, toMs)) return null
        val from = (fromMs / 10).toInt(); val n = ((toMs - fromMs) / 10).toInt()
        if (n <= 0) return null
        val x = speech(heard, from, n) ?: return null
        val reach = (most / 10).toInt()
        val xc = squeeze(x, COARSE)
        fun fit(speed: Double): Fit? {
            // s[k] is the lines at bin from - reach + k: from as far back to as far on as they may be moved.
            val s = edges(lines, speed, from - reach, n + 2 * reach)
            val y = scores(xc, squeeze(s, COARSE), reach / COARSE)
            val sorted = y.sortedArray()
            val median = sorted[y.size / 2]
            val spread = DoubleArray(y.size) { abs(y[it] - median) }.also { it.sort() }[y.size / 2] * 1.4826
            if (spread <= 1e-9) return null
            val best = y.indices.maxBy { y[it] }
            // The best of all the rest, more than a second away: a timing must stand out from that too.
            val second = y.indices.filter { abs(it - best) > 1000 / 10 / COARSE }.maxOfOrNull { y[it] } ?: median
            return Fit(speed, s, best, (y[best] - median) / spread, (y[best] - median) / max(second - median, 1e-9))
        }
        val same = fit(1.0)
        val other = speeds.filter { it != 1.0 }.mapNotNull { fit(it) }.maxByOrNull { it.sure }
        // Another speed must stand out from the same by a fifth: a film whose lines drift stands at the same speed only where it is
        // near the start.
        val f = if (other != null && (same == null || other.sure > same.sure * 1.2 && other.sure >= least + SPEED_MORE)) other else same ?: return null
        val far = abs(f.best * COARSE - reach) * 10L > FAR_MS && f.speed == 1.0
        val short = if (heard.heardIn(fromMs, toMs) * 10L < SHORT_MS) SHORT_MORE else 0.0
        if (least > 0 && (f.sure < least + short + (if (f.speed != 1.0) SPEED_MORE else if (far) FAR_MORE else 0.0) || f.ahead < 1.15)) return null
        // Enough of the lines must be spoken in what was heard, moved so.
        val moved = f.best * COARSE - reach
        if (least > 0 && lines.count { val at = (it.fromMs * f.speed / 10).toInt() + moved; at >= from && at < from + n } < ENOUGH_LINES) return null
        // Finer, within a tenth and a half either side: the delay, and how well the lines fall there.
        fun finer(f: Fit): Pair<Int, Double> {
            val dc = f.best * COARSE - reach
            var fine = dc; var top = Double.NEGATIVE_INFINITY
            for (d in dc - 15..dc + 15) {
                var acc = 0.0
                for (i in 0 until n) { val j = i - d + reach; if (j in f.s.indices) acc += x[i] * f.s[j] }
                if (acc > top) { top = acc; fine = d }
            }
            return fine to top
        }
        // Speeds a thousandth apart (25 against 24 or 23.976) look alike over a few minutes: the one whose lines fall better.
        val (g, at) = (listOf(f) + (if (f.speed == 1.0) emptyList() else speeds.filter { it != f.speed && it != 1.0 && abs(it - f.speed) < .002 }.mapNotNull { fit(it) }))
            .map { it to finer(it) }.maxBy { it.second.second }.let { it.first to it.second.first }
        // The line timed for t shows at t × speed + d: at the start, a delay of d / speed (and so much more as it plays).
        val t = Timing((at * 10L / g.speed).roundToLong(), f.sure, g.speed)
        // What fits by chance does so by a few lines in one place: a true timing holds in each half of what was heard.
        val half = (fromMs + toMs) / 2
        return t.takeIf { least <= 0 || agrees(heard, lines, fromMs, half, t) && agrees(heard, lines, half, toMs, t) }
    }

    /** Whether the speech from [fromMs] to [toMs] speaks for [t], or there is too little there to say: lines moved by it fall on it better than at most other shifts. */
    private fun agrees(heard: Heard, lines: List<Said>, fromMs: Long, toMs: Long, t: Timing): Boolean {
        val d = (t.delayMs * t.speed / 10).roundToLong()
        val from = (fromMs / 10).toInt(); val n = ((toMs - fromMs) / 10).toInt()
        val there = lines.count { it.toMs * t.speed / 10 + d > from && it.fromMs * t.speed / 10 + d < from + n }
        if (there < 8 || heard.heardIn(fromMs, toMs) * 10L < ENOUGH_MS / 2) return true
        val x = speech(heard, from, n) ?: return true
        val reach = 3000
        val y = scores(squeeze(x, COARSE), squeeze(edges(lines, t.speed, from - d.toInt() - reach, n + 2 * reach), COARSE), reach / COARSE)
        val at = y.size / 2; val here = (at - 2..at + 2).maxOf { y[it] }
        return y.count { it > here } < y.size / 20
    }

    /** Hundredths taken together in the first, coarse look. */
    private const val COARSE = 10

    /**
     * Where [lines] at [speed] begin (up from half a second before to half a second after) and end (down, for half as much, as a
     * line often stays a while after what is said), in [size] hundredths from [base]. Beginnings tell far better than what lies under
     * the lines where a film talks all through.
     */
    private fun edges(lines: List<Said>, speed: Double, base: Int, size: Int): FloatArray {
        val s = FloatArray(size)
        for (l in lines) {
            val a = (l.fromMs * speed / 10).toInt() - base; val b = (l.toMs * speed / 10).toInt() - base
            if (b < -EDGE || a > size + EDGE) continue
            for (k in -EDGE until EDGE) {
                if (a + k in 0 until size) s[a + k] += if (k < 0) -1f else 1f
                if (b + k in 0 until size) s[b + k] += if (k < 0) .5f else -.5f
            }
        }
        return s
    }
    private const val EDGE = 50

    /** How well the lines fall on the speech at each shift, [reach] either way, less how they do within two seconds around it: a true one is a narrow peak. */
    private fun scores(x: FloatArray, s: FloatArray, reach: Int): DoubleArray {
        // A delay d puts the line at t at t + d: heard bin i meets the line at i - d, s index i - d + reach.
        val score = DoubleArray(2 * reach + 1) { k ->
            val by = 2 * reach - k
            var acc = 0f
            for (i in 0 until min(x.size, s.size - by)) acc += x[i] * s[i + by]
            acc.toDouble()
        }
        // Against how much of the lines is there at that shift: one with few of them in what was heard fits by chance more easily, and
        // one with next to none says nothing.
        val sum = DoubleArray(s.size + 1); for (i in s.indices) sum[i + 1] = sum[i] + s[i] * s[i]
        val lines = DoubleArray(score.size) { k -> val by = 2 * reach - k; sum[min(s.size, by + x.size)] - sum[min(s.size, by)] }
        val usual = max(lines.max() * .5, 1e-9)
        for (k in score.indices) score[k] /= sqrt(max(lines[k], usual))
        return lessAround(score, 200 / COARSE)
    }
    private fun lessAround(a: DoubleArray, w: Int): DoubleArray {
        val sum = DoubleArray(a.size + 1); for (i in a.indices) sum[i + 1] = sum[i] + a[i]
        return DoubleArray(a.size) { val lo = max(0, it - w); val hi = min(a.size, it + w + 1); a[it] - (sum[hi] - sum[lo]) / (hi - lo) }
    }

    /**
     * How much like speech each hundredth is against the three seconds either side: how loud it is, and as much how its loudness
     * flutters (syllables do; music and rain are steadier). So a loud scene counts no more than a quiet one; 0 where nothing was
     * heard. Null where nothing was.
     */
    private fun speech(heard: Heard, from: Int, n: Int): FloatArray? {
        val db = FloatArray(n) { heard.level(from + it) }
        val have = BooleanArray(n) { !db[it].isNaN() }
        val known = FloatArray(have.count { it }); var h = 0
        for (i in 0 until n) if (have[i]) known[h++] = db[i]
        if (known.isEmpty()) return null
        // A floor: nothing quieter than the room's own hush (a fifth of the way up what was heard) counts.
        known.sort()
        val floor = known[known.size / 5]
        for (i in 0 until n) if (have[i]) db[i] = max(db[i], floor)
        /** The mean of [a] within [w] either side of each, of what was heard. */
        fun around(a: FloatArray, w: Int): FloatArray {
            val sum = DoubleArray(n + 1); val cnt = IntArray(n + 1)
            for (i in 0 until n) { sum[i + 1] = sum[i] + (if (have[i]) a[i] else 0f); cnt[i + 1] = cnt[i] + (if (have[i]) 1 else 0) }
            return FloatArray(n) { val lo = max(0, it - w); val hi = min(n, it + w + 1); ((sum[hi] - sum[lo]) / max(1, cnt[hi] - cnt[lo])).toFloat() }
        }
        /** Each part counted as much as any other: a scale of 1 all through. */
        fun scaled(a: FloatArray): FloatArray {
            var sum = 0.0; for (i in 0 until n) if (have[i]) sum += a[i] * a[i]
            val sd = sqrt(sum / known.size).toFloat()
            return FloatArray(n) { if (have[it] && sd > 1e-6f) a[it] / sd else 0f }
        }
        val mean = around(db, AROUND)
        val loud = scaled(FloatArray(n) { (db[it] - mean[it]).coerceIn(-12f, 12f) })
        val moves = around(FloatArray(n) { if (it >= 3 && have[it] && have[it - 3]) min(abs(db[it] - db[it - 3]), 12f) else 0f }, 15)
        val still = around(moves, AROUND)
        val flutter = scaled(FloatArray(n) { moves[it] - still[it] })
        return scaled(FloatArray(n) { loud[it] + flutter[it] })
    }
    private const val AROUND = 300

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
    /** Where the last look as it plays would have moved lines already timed. */
    private var again: Timing? = null
    private var aheadDone = false
    private var job: kotlinx.coroutines.Job? = null
    /** The one under way was asked for (Time by speech pressed), so says how it went; else it was by itself, and quiet but for a move. */
    private var asked = false

    /** Another stream opened: what was heard of the last is let go. */
    fun opened() { job?.cancel(); leave(); left.clear(); heard.clear(); tap.reset(); lines = null; again = null; timedAt = -1; aheadDone = false; state = TimingState.Idle }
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
        shown = id; name = label; lines = null; again = null; timedAt = -1; aheadDone = false; state = TimingState.Idle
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
                kotlinx.coroutines.delay(everyMs)
                // Turned off as it reads ahead by itself: it moves nothing any more. One timed by pressing Time by speech is kept in
                // time where the sound is heard as it plays: an advert or a cut later on moves its lines too.
                if (!auto() && !(chosen && tapping)) { if (!asked) job?.cancel(); continue }
                if (byHand || lines == null || job?.isActive == true || !player.playing) continue
                val at = player.positionMs; val which = shown
                if (tapping) {
                    // Once there is enough, then again every minute and a half (a cut or an advert may have moved it on).
                    if (timedAt >= 0 && at - timedAt in 0..90_000) continue
                    val t = timed(lines!!, maxOf(0, at - 480_000), at) ?: continue
                    // Turned off, moved by hand or another put on as it was worked out: let be.
                    if (byHand || shown != which || job?.isActive == true) continue
                    val first = timedAt < 0
                    val moves = t.speed != speed || kotlin.math.abs(t.at(at) - shownDelay(delay())) >= (if (first) 250 else 500)
                    // Timed already, they are moved again only where the next look, with more heard, says the same.
                    val before = again; again = if (moves) t else null
                    if (moves && !first && (before == null || before.speed != t.speed || kotlin.math.abs(before.at(at) - t.at(at)) >= 300)) continue
                    timedAt = at; again = null
                    if (moves) set(t, true)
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
            fun asIs(t: Timing) = t.speed == speed && kotlin.math.abs(t.at(at) - shownDelay(delay())) < (if (!asked && timedAt >= 0) 500 else 200)
            // What was heard as it played may do already, where it moves them; else two minutes at a time ahead, up to eight. Pressed,
            // they look wrong: that they are right is said only once what comes next was heard too, not by what is past (an advert or
            // a cut since) nor twice by the same sound.
            var found = timed(said, from, at, at)
            var fresh = 0L
            val ear = Ear(heard)
            var to = at
            var read = true
            val began = kotlin.time.TimeSource.Monotonic.markNow()
            while (to < minOf(at + 480_000, end)) {
                val f = found
                if (f != null && !(asked && asIs(f) && fresh < 120_000)) break
                val next = minOf(to + 120_000, end)
                val gap = heard.gapFrom(to, next)
                if (gap < next) {
                    // A stream that stalls, or comes too slowly to be of use, is given up rather than listened to for ever.
                    val left = aheadMs - began.elapsedNow().inWholeMilliseconds
                    read = left > 0 && (kotlinx.coroutines.withTimeoutOrNull(minOf(pieceMs, left)) { player.hearAhead(gap, next, ear) } ?: false)
                    if (!read) break
                    fresh += next - gap
                }
                to = next
                found = timed(said, from, to, at)
            }
            when {
                found == null -> if (asked) state = TimingState.Failed(if (!read && !tapping) tr("Couldn't read this stream's sound") else tr("These subtitles don't clearly match the speech, so they weren't moved"))
                // Again by itself, it moves them only where they are clearly off (as while it is heard playing: [follow]).
                asIs(found) -> { timedAt = at; if (asked) { chosen = true; byHand = false; state = TimingState.Right } }
                else -> { timedAt = at; set(found, !asked) }
            }
        }
    }
    /** By the sound as it is heard: moved against the picture ([Player.delaySound]), the lines go with it. */
    private suspend fun timed(said: List<Said>, fromMs: Long, toMs: Long, nearMs: Long = toMs) = withContext(Dispatchers.Default) { Timer.time(heard, said, fromMs, toMs, nearMs = nearMs)?.let { t -> player.soundDelayMs.let { if (it == 0L) t else t.copy(delayMs = t.delayMs + it) } } }
    private fun set(t: Timing, byItself: Boolean) {
        val (before, beforeSpeed) = origin ?: (delay() to speed).also { origin = it }
        if (!byItself) { chosen = true; byHand = false }
        put(t.delayMs, t.speed)
        state = TimingState.Moved(t.delayMs, before, byItself, t.speed, beforeSpeed)
    }
    /** The most two minutes of sound read ahead may take to come, and the most all reading ahead may take. */
    internal var pieceMs = 60_000L
    internal var aheadMs = 150_000L
    /** How often it is looked whether what was heard as it plays times them. */
    internal var everyMs = 15_000L
}

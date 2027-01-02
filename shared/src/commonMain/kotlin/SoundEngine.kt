package com.streamlah

import kotlin.math.*

/**
 * [SongSound] done here, sample by sample, where the system's player has no such filters (Android). Told anew what to do between
 * two pieces of sound; what it holds of the last ones (echoes, the filters' own memory) goes on, so a slider moved doesn't click.
 */
class SoundEngine(private val rate: Int, private val channels: Int) {
    private var sound: SongSound? = null
    /** One part of the equaliser: a band of its own, or a point of a free curve, which may go along too. Where it stands and is going: a dB, a 24th of an octave at a time, some two hundred a second, so nothing jumps. */
    private class Slot(var hz: Double, channels: Int) { var at = 0.0; var to = 0.0; var hzTo = hz; var wide = 1.0; var wideTo = 1.0; var filter: SoundBiquad? = null; val memory = DoubleArray(4 * channels); val still get() = at == to && (to == 0.0 || hz == hzTo && wide == wideTo) }
    private val bands = SongSound.HZ.map { Slot(it.toDouble(), channels) }; private val slots = bands + List(SoundPoint.MOST) { Slot(1000.0, channels) }
    private var preAt = 0.0; private var preTo = 0.0; private var pre = 1f; private var gliding = false; private val slice = (rate / 200).coerceAtLeast(1); private var left = 0
    private var effects: List<Effect> = emptyList(); private var held = 1f; private val release = 1 - exp(-1.0 / (.08 * rate)).toFloat()
    private val sideAt = floatArrayOf(1f, 1f); private val sideTo = floatArrayOf(1f, 1f); private val sideBy = 1 - exp(-1.0 / (.02 * rate)).toFloat()
    /** Nothing to do: the sound is left as it is, to the last bit. */
    val idle get() = sound == null && !gliding

    fun set(s: SongSound?) {
        val now = s?.takeIf { x -> !(x.flat && x.side == 0 && x.effects.all { it.kind == SoundEffect.Slowed || it.kind == SoundEffect.SpedUp }) }
        val was = sound; if (now == was) return
        sound = now
        for (x in slots) x.to = 0.0
        if (now != null && now.free) now.points.forEachIndexed { i, p -> slots[bands.size + i].let { x -> if (p.hz < rate * .49) { x.to = p.db.toDouble(); x.hzTo = p.hz.toDouble(); x.wideTo = p.wide / 10.0 } } }
        else if (now != null) bands.forEachIndexed { i, x -> if (x.hz < rate * .49) x.to = now.bands[i].toDouble() }
        preTo = now?.room() ?: 0.0; gliding = preAt != preTo || slots.any { !it.still }
        // One of two sides or as both alike; a sound of more is only given the equaliser.
        effects = if (now == null || channels != 2) emptyList() else now.path.mapNotNull { (e, k) -> (effects.firstOrNull { it.kind == e } ?: Effect(e, rate).takeIf { it.does })?.also { it.dial(k) } }
        val (l, r) = now?.sides ?: (1f to 1f); sideTo[0] = l; sideTo[1] = r; if (now == null) { sideAt[0] = 1f; sideAt[1] = 1f }
    }

    private fun near(a: Double, b: Double) = if (abs(b - a) <= 1) b else if (b > a) a + 1 else a - 1
    private fun glide() {
        gliding = false
        if (preAt != preTo) { preAt = near(preAt, preTo); pre = 10.0.pow(preAt / 20).toFloat(); gliding = preAt != preTo }
        for (x in slots) if (!x.still) {
            // Silent until now: it begins where it is wanted.
            if (x.at == 0.0) { x.hz = x.hzTo; x.wide = x.wideTo; x.memory.fill(0.0) }
            x.at = near(x.at, x.to); val step = 2.0.pow(1 / 24.0)
            x.hz = if (x.hzTo > x.hz) min(x.hzTo, x.hz * step) else max(x.hzTo, x.hz / step); x.wide = if (x.wideTo > x.wide) min(x.wideTo, x.wide + .1) else max(x.wideTo, x.wide - .1)
            if (!x.still) gliding = true
            x.filter = if (x.at == 0.0) null else SoundBiquad.band(x.hz, x.at, rate, x.wide)
        }
    }

    /** [x]: [frames] of sound, their channels one after another, -1 to 1; changed where it is. */
    fun run(x: FloatArray, frames: Int) {
        if (idle) return
        val n = frames * channels
        var from = 0
        while (from < n) {
            if (left == 0) { left = slice; if (gliding) glide() }
            val end = if (gliding) min(n, from + left * channels) else n
            left = if (gliding) left - (end - from) / channels else 0
            if (pre != 1f) for (i in from until end) x[i] *= pre
            for (s in slots) s.filter?.let { b -> for (c in 0 until channels) pass(b, s.memory, c, x, end, channels, from) }
            from = end
        }
        for (e in effects) e.run(x, frames)
        if (channels == 2 && (sideTo[0] != 1f || sideTo[1] != 1f || sideAt[0] < .9999f || sideAt[1] < .9999f)) { var i = 0; while (i < n) { for (c in 0..1) { sideAt[c] += (sideTo[c] - sideAt[c]) * sideBy; x[i + c] *= sideAt[c] }; i += 2 } }
        // What goes over is held down, at once, and let go of slowly.
        val top = SoundDials.LIMIT.toFloat(); var i = 0
        while (i < n) {
            var peak = 0f; for (c in 0 until channels) peak = max(peak, abs(x[i + c]))
            val want = if (peak > top) top / peak else 1f
            held = if (want < held) want else held + (want - held) * release
            if (held < .99999f) for (c in 0 until channels) x[i + c] *= held
            i += channels
        }
    }

    /** From another place in the song, or another song: the echoes of the last are gone. */
    fun clear() { slots.forEach { it.memory.fill(0.0) }; effects.forEach { it.clear() }; held = 1f }

    /** A song's delays: what was a while ago, read between samples too. */
    private class Line(size: Int) {
        private val b = FloatArray(size + 4); private var at = 0
        fun put(x: Float) { b[at] = x; at = if (at + 1 == b.size) 0 else at + 1 }
        /** [ago] samples before the last put. */
        fun ago(ago: Int): Float { var i = at - 1 - ago; if (i < 0) i += b.size; return b[i] }
        fun between(ago: Float): Float { val i = ago.toInt(); val f = ago - i; return ago(i) * (1 - f) + ago(i + 1) * f }
        fun clear() = b.fill(0f)
    }

    private class Effect(val kind: SoundEffect, private val rate: Int) {
        val does = kind != SoundEffect.Slowed && kind != SoundEffect.SpedUp
        private var k = .6f; private var filters: List<SoundBiquad> = emptyList(); private val memory = List(4) { DoubleArray(8) }
        private fun ms(x: Int) = x * rate / 1000
        private val hall = kind == SoundEffect.BigHall || kind == SoundEffect.Dreamy; private val sways = kind == SoundEffect.OldTape || kind == SoundEffect.Underwater
        private val near = if (hall) List(2) { Line(ms(SoundDials.near.last()) + 1) } else emptyList(); private val far = if (hall) List(2) { Line(ms(SoundDials.far.last()) + 1) } else emptyList()
        private val sway = if (sways) List(2) { Line(ms(5) + 2) } else emptyList(); private val shake = if (sways) List(2) { Line(ms(5) + 2) } else emptyList()
        private var turn = 0.0; private var slow = 0.0; private var quick = 0.0; private var level = 0f
        private var seed = 0x2545F491; private val pink = FloatArray(6); private var side = FloatArray(0)

        fun dial(k: Float) {
            this.k = k; val d = SoundDials
            filters = when (kind) {
                SoundEffect.LateNight -> listOf(SoundBiquad.lowShelf(120.0, d.shelf(k), rate)); SoundEffect.SingIt -> listOf(SoundBiquad.low(d.SUNG_ABOVE, rate))
                SoundEffect.OldTape -> listOf(SoundBiquad.high(60.0, rate), SoundBiquad.low(d.tapeTop(k), rate)); SoundEffect.BigHall, SoundEffect.Dreamy -> listOf(SoundBiquad.high(d.WET_LOW, rate), SoundBiquad.low(d.WET_TOP, rate))
                SoundEffect.OldRadio -> listOf(SoundBiquad.high(d.radioLow(k), rate), SoundBiquad.high(d.radioLow(k), rate), SoundBiquad.low(d.radioTop(k), rate)); SoundEffect.Underwater -> List(2) { SoundBiquad.low(d.waterTop(k), rate) }
                else -> emptyList()
            }
        }
        fun clear() { memory.forEach { it.fill(0.0) }; (near + far + sway + shake).forEach { it.clear() }; level = 0f }

        private fun filter(x: FloatArray, n: Int) { filters.forEachIndexed { i, b -> for (c in 0..1) pass(b, memory[i], c, x, n, 2) } }
        private fun white(): Float { seed = seed xor (seed shl 13); seed = seed xor (seed ushr 17); seed = seed xor (seed shl 5); return seed / 2147483648f }
        /** Paul Kellet's. */
        private fun hiss(): Float {
            val w = white()
            pink[0] = .99886f * pink[0] + w * .0555179f; pink[1] = .99332f * pink[1] + w * .0750759f; pink[2] = .969f * pink[2] + w * .153852f; pink[3] = .8665f * pink[3] + w * .3104856f; pink[4] = .55f * pink[4] + w * .5329522f; pink[5] = -.7616f * pink[5] - w * .016898f
            return (pink[0] + pink[1] + pink[2] + pink[3] + pink[4] + pink[5] + w * .5362f) * .11f
        }
        /** Read a little earlier and later in turn, [often] a second, as far as [deep] of 5 ms. */
        private fun swayed(l: List<Line>, x: FloatArray, n: Int, often: Double, deep: Double, from: Double): Double {
            var p = from; val by = often / rate; val half = (rate * .005 * deep / 2).toFloat(); var i = 0
            while (i < n) { val ago = half * (1 + sin(2 * PI * p).toFloat()); for (c in 0..1) { l[c].put(x[i + c]); x[i + c] = l[c].between(ago) }; p += by; if (p >= 1) p -= 1.0; i += 2 }
            return p
        }

        fun run(x: FloatArray, frames: Int) {
            val n = frames * 2; val d = SoundDials
            when (kind) {
                SoundEffect.LateNight -> {
                    filter(x, n)
                    val up = 1 - exp(-1.0 / (.02 * rate)).toFloat(); val down = 1 - exp(-1.0 / (.4 * rate)).toFloat(); val lift = d.lift(k).toFloat(); val bend = (1 / d.ratio(k) - 1).toFloat(); val over = d.OVER.toFloat(); var i = 0
                    while (i < n) { val p = max(abs(x[i]), abs(x[i + 1])); level += (p - level) * if (p > level) up else down; val g = (if (level > over) (level / over).pow(bend) else 1f) * lift; x[i] *= g; x[i + 1] *= g; i += 2 }
                }
                SoundEffect.SingIt -> {
                    if (side.size < n) side = FloatArray(n)
                    val s = side; var i = 0
                    while (i < n) { val l = x[i]; val r = x[i + 1]; s[i] = l * (1 - .5f * k) - r * .5f * k; s[i + 1] = l * .5f * k + r * (1 - 1.5f * k); val m = (l + r) / 2; x[i] = m; x[i + 1] = m; i += 2 }
                    filter(x, n); val up = 1 + .5f * k
                    for (j in 0 until n) x[j] = (s[j] + x[j] * k) * up
                }
                SoundEffect.OldTape -> {
                    slow = swayed(sway, x, n, d.WOW, d.wow(k), slow); quick = swayed(shake, x, n, d.FLUTTER, d.flutter(k), quick); filter(x, n)
                    val h = d.hiss(k).toFloat(); var i = 0; while (i < n) { val z = hiss() * h; x[i] += z; x[i + 1] += z; i += 2 }
                }
                SoundEffect.Underwater -> { filter(x, n); slow = swayed(sway, x, n, d.SWAY, d.sway(k), slow); for (j in 0 until n) x[j] *= 1.4f }
                SoundEffect.BigHall, SoundEffect.Dreamy -> {
                    if (side.size < n) side = FloatArray(n)
                    val s = side; x.copyInto(s, 0, 0, n)
                    for (c in 0..1) { var i = c; while (i < n) {
                        near[c].put(x[i]); var a = 0f; for (j in 0..3) a += near[c].ago(ms(d.near[j])) * d.nearBy[j].toFloat()
                        far[c].put(a); var b = a * .6f; for (j in 0..3) b += far[c].ago(ms(d.far[j])) * d.farBy[j].toFloat()
                        x[i] = b; i += 2 } }
                    filter(x, n); val wet = d.wet(k).toFloat()
                    for (j in 0 until n) x[j] = s[j] + x[j] * wet
                }
                SoundEffect.RoundHead -> {
                    val by = d.turns(k) / rate; val deep = d.turned(k).toFloat(); var i = 0
                    while (i < n) { val w = sin(2 * PI * turn).toFloat(); x[i] *= 1 - deep * (1 - w) / 2; x[i + 1] *= 1 - deep * (1 + w) / 2; turn += by; if (turn >= 1) turn -= 1.0; i += 2 }
                }
                SoundEffect.OldRadio -> {
                    var i = 0; while (i < n) { val m = (x[i] + x[i + 1]) / 2; x[i] = m; x[i + 1] = m; i += 2 }
                    filter(x, n); val h = d.crackle(k).toFloat(); i = 0
                    while (i < n) { val z = white() * h; x[i] = x[i] * 1.6f + z; x[i + 1] = x[i + 1] * 1.6f + z; i += 2 }
                }
                SoundEffect.Wide -> { val m = d.apart(k).toFloat(); var i = 0; while (i < n) { val a = (x[i] + x[i + 1]) / 2; x[i] = a + (x[i] - a) * m; x[i + 1] = a + (x[i + 1] - a) * m; i += 2 } }
                SoundEffect.BothEars -> { var i = 0; while (i < n) { val m = (x[i] + x[i + 1]) / 2; x[i] = m; x[i + 1] = m; i += 2 } }
                SoundEffect.Slowed, SoundEffect.SpedUp -> {}
            }
        }
    }

    private companion object {
        /** [b] over one channel of [x]; [m] is its memory, four numbers a channel. */
        fun pass(b: SoundBiquad, m: DoubleArray, c: Int, x: FloatArray, n: Int, step: Int, from: Int = 0) {
            val o = c * 4; var x1 = m[o]; var x2 = m[o + 1]; var y1 = m[o + 2]; var y2 = m[o + 3]; var i = from + c
            while (i < n) { val v = x[i].toDouble(); val y = b.b0 * v + b.b1 * x1 + b.b2 * x2 - b.a1 * y1 - b.a2 * y2; x2 = x1; x1 = v; y2 = y1; y1 = y; x[i] = y.toFloat(); i += step }
            // So small that nothing is heard: none, or a slow chip crawls at it.
            if (abs(y1) < 1e-20) y1 = 0.0; if (abs(y2) < 1e-20) y2 = 0.0
            m[o] = x1; m[o + 1] = x2; m[o + 2] = y1; m[o + 3] = y2
        }
    }
}

/**
 * Quiet songs and loud ones brought to about the same: how loud it has been lately ([LOUD] is meant), slowly followed, so what is soft and
 * loud within a song stays so. Near silence counts for nothing. mpv's dynaudnorm does the same elsewhere ([mpvPath]).
 */
class SongLevel(private val rate: Int, private val channels: Int) {
    private val piece = rate / 20; private var sum = 0.0; private var n = 0; private var mean = 0.0; private var heard = 0; private var to = 1f; private var at = 1f; private var held = 1f
    private val by = 1 - exp(-1.0 / (1.2 * rate)).toFloat(); private val release = 1 - exp(-1.0 / (.08 * rate)).toFloat()
    fun clear() { sum = 0.0; n = 0; mean = 0.0; heard = 0 }
    fun run(x: FloatArray, frames: Int) {
        var i = 0
        repeat(frames) {
            var s = 0.0; var peak = 0f; for (c in 0 until channels) { val v = x[i + c]; s += v * v; peak = max(peak, abs(v)) }
            sum += s / channels
            if (++n == piece) {
                val now = sum / n; sum = 0.0; n = 0
                if (now > 1e-5) { heard++; mean += (now - mean) / min(heard, 160); to = (LOUD / sqrt(mean)).coerceIn(.2, MOST).toFloat(); if (heard == 1) at = to }
            }
            at += (to - at) * by
            val want = if (peak * at > .97f) .97f / (peak * at) else 1f; held = if (want < held) want else held + (want - held) * release
            val g = at * held; for (c in 0 until channels) x[i + c] *= g
            i += channels
        }
    }
    companion object { const val LOUD = .11; const val MOST = 4.0; /** Softer than this (dB) is silence. */ const val SILENT = -55 }
}

/**
 * The song's beat, heard in its low notes as they pass: [hear] is given each piece on its way to the speaker, in [Short]s, and [at] says how
 * hard it strikes as a place in it is heard, a moment later: 1 on the beat, falling off to 0. Told on one thread, asked on another.
 */
class SongBeat(private val rate: Int, private val channels: Int) {
    private val piece = (rate / 50).coerceAtLeast(1); private val deep = (1 - exp(-2 * PI * 150 / rate)).toFloat()
    private val whens = LongArray(KEPT) { Long.MIN_VALUE }; private val hits = FloatArray(KEPT * ALL); @kotlin.concurrent.Volatile private var n = 0
    private val wide = (1 - exp(-2 * PI * 2000 / rate)).toFloat(); private var body = 0f; private val sums = DoubleArray(ALL); private val tops = FloatArray(ALL)
    private var one = 0f; private var two = 0f; private var sum = 0.0; private var count = 0; private var mean = 0f; private var most = 0f; private var hit = 0f
    /** One moment of the sound, its channels together ([l], [r]: left and right), heard at [us] of what plays. */
    private fun step(x: Float, l: Float, r: Float, us: Long) {
        body += wide * (x - body); val mid = body - one; val high = x - body; sums[1] += l * l; sums[2] += r * r; sums[3] += two * two; sums[4] += mid * mid; sums[5] += high * high
        one += deep * (x - one); two += deep * (one - two); sum += two * two
        if (++count < piece) return
        val now = sqrt(sum / count).toFloat(); sum = 0.0; count = 0
        mean += (now - mean) * .02f; most = maxOf(now, most * .994f)
        val over = if (most < .004f) 0f else ((now - mean * 1.1f) / (most - mean * 1.1f).coerceAtLeast(most * .15f)).coerceIn(0f, 1f)
        hit = maxOf(over, hit * .88f); val i = n % KEPT; hits[i * ALL] = hit
        // Each against the loudest it was lately, but a band there is next to nothing of stays low; left and right against the louder of the two.
        for (k in 1 until ALL) { val v = sqrt(sums[k] / piece).toFloat(); sums[k] = 0.0; tops[k] = maxOf(v, tops[k] * .9985f); hits[i * ALL + k] = v }
        for (k in 1 until ALL) { val top = maxOf(tops[1], tops[2]).let { all -> if (k < 3) all else maxOf(tops[k], all * .1f) }; hits[i * ALL + k] = if (top < .003f) 0f else (hits[i * ALL + k] / top).coerceIn(0f, 1f) }
        whens[i] = us; n = (n + 1) and 0x3FFFFFFF
    }
    fun hear(frames: Int, fromUs: Long, sample: (Int) -> Short) { for (f in 0 until frames) { var x = 0f; for (c in 0 until channels) x += sample(f * channels + c); step(x / channels / 32768f, sample(f * channels) / 32768f, sample(f * channels + minOf(1, channels - 1)) / 32768f, fromUs + f * 1_000_000L / rate) } }
    /** Null where nothing of it has been heard yet. */
    fun at(us: Long): Float? = place(us).let { if (it < 0) null else hits[it * ALL] }
    /** The same with how loud it is, in [into]: its beat, left, right, its low, middle and high notes, 0 to 1 each. False where nothing of it has been heard yet. */
    fun at(us: Long, into: FloatArray): Boolean { val i = place(us); if (i < 0) return false; for (k in 0 until ALL) into[k] = hits[i * ALL + k]; return true }
    private fun place(us: Long): Int { val last = n; for (k in 1..minOf(last, KEPT - 2)) { val i = (last - k).mod(KEPT); if (whens[i] <= us) return if (us - whens[i] < 400_000) i else -1 }; return -1 }
    fun clear() { n = 0; one = 0f; two = 0f; sum = 0.0; count = 0; hit = 0f; body = 0f; sums.fill(0.0); tops.fill(0f) }
    companion object { /** Some ten seconds of it. */ private const val KEPT = 512; /** What is kept of each moment. */ const val ALL = 6 }
}

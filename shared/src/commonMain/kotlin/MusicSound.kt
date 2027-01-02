package com.streamlah

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable
import kotlin.math.*

/*
 * How music sounds, as the person set it: an equaliser of ten bands and one effect, how strong it is said by one number. Computers and
 * iPhones play it by mpv's filters ([mpvFilters]); Android by the app's own ([SoundEngine]), made to sound the same. Songs alone: a film,
 * an audiobook and a station play as they are.
 */

/** What an effect does to a song. Kept and sent by its name: one a device doesn't know plays as none. */
enum class SoundEffect(val word: String, val about: String, /** How strong it is can be set. */ val dial: Boolean = true) {
    Slowed("Slowed", "Slower and deeper"), SpedUp("Sped up", "Faster and higher"), LateNight("Late night", "Soft bass, even volume"), SingIt("Sing it yourself", "The singer turned down"),
    OldTape("Old tape", "Wobble and a little hiss"), BigHall("Big hall", "Echo of a large room"), RoundHead("Round your head", "For headphones"), OldRadio("Old radio", "Thin and crackly"),
    Dreamy("Dreamy", "Slow, in a big hall"), Underwater("Underwater", "Deep and muffled"), Wide("Wide", "More room between the sides"), BothEars("Same in both ears", "For one earbud, or hearing with one ear", false);
    val label get() = tr(word); val note get() = tr(about)
    /** The two can't both be heard: one speeds and one slows, or one takes away the sides the other plays with. */
    fun clashes(o: SoundEffect) = o != this && GROUPS.any { this in it && o in it } && !(setOf(this, o) == setOf(RoundHead, Wide))
    companion object {
        private val GROUPS = listOf(setOf(Slowed, SpedUp, Dreamy), setOf(BigHall, Dreamy), setOf(BothEars, RoundHead, Wide))
        /** As the sound goes through them, whatever order they were chosen in: what makes one side of two before what moves between them, and both ears alike last. */
        val PATH = listOf(Slowed, SpedUp, SingIt, OldTape, OldRadio, Underwater, Wide, BigHall, Dreamy, LateNight, RoundHead, BothEars)
    }
}

/** An equaliser ready made: how much louder (or softer) each band is, in dB. */
enum class SoundPreset(val word: String, vararg val bands: Int) {
    Flat("Flat", 0, 0, 0, 0, 0, 0, 0, 0, 0, 0), Bass("Bass", 5, 5, 4, 2, 0, 0, 0, 1, 1, 1), Voice("Vocals", -4, -3, -1, 1, 3, 4, 4, 3, 1, 0), Bright("Treble", -1, -1, 0, 0, 0, 1, 2, 4, 5, 6),
    Warm("Warmer", 2, 3, 3, 3, 2, 0, -1, -2, -2, -3), SmallSpeaker("Small speaker", -8, -4, 3, 4, 2, 1, 2, 3, 2, 0), DeepBass("Deep bass", 9, 8, 5, 1, 0, 0, 0, 0, 0, 0), LessBass("Less bass", -9, -7, -5, -2, 0, 0, 0, 0, 0, 0),
    Pop("Pop", -1, 1, 2, 3, 2, 0, 1, 2, 2, 2), Rock("Rock", 4, 4, 3, 1, -1, -1, 1, 3, 4, 4), HipHop("Hip-hop", 6, 6, 3, 2, -1, -1, 1, 0, 2, 3), Electronic("Electronic", 5, 5, 2, 0, -2, 1, 1, 2, 4, 5),
    Jazz("Jazz", 3, 2, 1, 2, -1, -1, 0, 1, 3, 3), Classical("Classical", 3, 2, 1, 0, 0, 0, -1, 1, 2, 3), Acoustic("Acoustic", 3, 3, 2, 1, 2, 1, 2, 3, 2, 2), Earbuds("Earbuds", 4, 4, 2, 0, -1, 0, 1, -1, 1, 3),
    Car("Car", 5, 4, 1, -2, -1, 1, 2, 2, 3, 3), TvSpeakers("TV speakers", -5, -2, 2, 2, 1, 2, 3, 3, 2, 1);
    val label get() = tr(word)
    companion object { /** Shown first; the rest under All presets. */ const val FIRST = 6; fun of(bands: List<Int>) = entries.firstOrNull { it.bands.toList() == bands } }
}

/** One more effect of a sound, with the first ([SongSound.effect]): its name, and how strong it is. */
@Serializable @Immutable data class SoundPart(val effect: String, val strong: Int = 60) { val kind get() = SoundEffect.entries.firstOrNull { it.name == effect } }

/** A point of a free curve: [db] louder or softer round [hz], [wide] octaves about it in tenths. */
@Serializable @Immutable data class SoundPoint(val hz: Int, val db: Int = 0, val wide: Int = 10) {
    fun tidy() = SoundPoint(hz.coerceIn(HZ), db.coerceIn(-SongSound.MOST, SongSound.MOST), wide.coerceIn(WIDE))
    companion object {
        val HZ = 20..20_000; val WIDE = 2..40; const val MOST = 8
        /** Where [hz] is on a curve drawn deep to high, 0 to 1: each octave as wide as the next. */
        fun place(hz: Int) = (ln(hz / 20.0) / ln(1000.0)).toFloat()
        /** What is at [x] of it, as round as an ear needs. */
        fun hz(x: Float): Int = round(20 * 1000.0.pow(x.coerceIn(0f, 1f).toDouble())).let { v -> val step = if (v < 100) 1 else if (v < 1000) 5 else if (v < 10_000) 50 else 100; (v / step).roundToLong().toInt() * step }.coerceIn(HZ)
        /** "480 Hz", "2.4 kHz". */
        fun said(hz: Int) = if (hz < 1000) tr("{1} Hz", hz) else tr("{1} kHz", (hz / 100).let { if (it % 10 == 0) "${it / 10}" else "${it / 10}.${it % 10}" })
    }
}

/**
 * A sound: ten bands in dB (-12 to 12), or a curve of the person's own points ([free], [points]); effects by their names, each as strong as
 * it is set (0 to 100): the first is [effect], the rest [also]. One kept has an [id] and a [name].
 */
@Serializable @Immutable
data class SongSound(val id: String = "", val name: String = "", val bands: List<Int> = FLAT, val effect: String? = null, val strong: Int = 60, /** Higher or lower by semitones (-12 to 12), as fast as before. */ val pitch: Int = 0, /** How fast, in hundredths (50 to 200), no higher or lower for it. */ val speed: Int = 100,
    val also: List<SoundPart> = emptyList(), /** The curve of [points] is heard, not the ten bands. */ val free: Boolean = false, val points: List<SoundPoint> = emptyList(), /** To the left (-100) or the right (100). */ val side: Int = 0) {
    /** The first effect. */
    val kind get() = SoundEffect.entries.firstOrNull { it.name == effect }
    /** All its effects, each with how strong it is. */
    val effects: List<SoundPart> get() = if (also.isEmpty()) listOfNotNull(effect?.let { SoundPart(it, strong) }?.takeIf { it.kind != null }) else (listOfNotNull(effect?.let { SoundPart(it, strong) }) + also).filter { it.kind != null }
    fun strong(e: SoundEffect): Int? = if (kind == e) strong else also.firstOrNull { it.effect == e.name }?.strong
    fun with(all: List<SoundPart>) = copy(effect = all.firstOrNull()?.effect, strong = all.firstOrNull()?.strong ?: 60, also = all.drop(1))
    /** [e] with the others, or without it where it is there. What can't be heard with it makes room for it. */
    fun toggled(e: SoundEffect) = with(effects.filter { it.kind != e && (strong(e) != null || !e.clashes(it.kind!!)) } + if (strong(e) != null) emptyList() else listOf(SoundPart(e.name)))
    fun strong(e: SoundEffect, k: Int) = with(effects.map { if (it.kind == e) it.copy(strong = k) else it })
    val flat get() = if (free) points.all { it.db == 0 } else bands.all { it == 0 }
    /** What its equaliser is made of: how high, how much, how wide (octaves). */
    val rises: List<Triple<Int, Int, Double>> get() = if (free) points.filter { it.db != 0 }.map { Triple(it.hz, it.db, it.wide / 10.0) } else HZ.indices.filter { bands[it] != 0 }.map { Triple(HZ[it], bands[it], 1.0) }
    /** It plays as songs are. */
    val plain get() = flat && effects.isEmpty() && pitch == 0 && speed == 100 && side == 0
    fun sameAs(o: SongSound) = free == o.free && (if (free) points == o.points else bands == o.bands) && pitch == o.pitch && speed == o.speed && side == o.side && effects.map { it.kind to if (it.kind?.dial == true) it.strong else 0 }.toSet() == o.effects.map { it.kind to if (it.kind?.dial == true) it.strong else 0 }.toSet()
    /** As it may come from another device or a link: every number within its ends. */
    fun tidy() = copy(name = name.filter { it >= ' ' }.trim().take(NAME), bands = List(HZ.size) { (bands.getOrNull(it) ?: 0).coerceIn(-MOST, MOST) }, strong = strong.coerceIn(0, 100), pitch = pitch.coerceIn(-MOST, MOST), speed = paced(speed),
        side = side.coerceIn(-100, 100), points = points.take(SoundPoint.MOST).map { it.tidy() }, also = also.filter { it.kind != null && it.effect != effect }.distinctBy { it.effect }.map { it.copy(strong = it.strong.coerceIn(0, 100)) })
    /** "Warm, Slowed": what it is made of. */
    val said: String get() = listOfNotNull(if (flat) null else eqSaid, *effects.map { it.kind!!.label }.toTypedArray(), if (pitch == 0) null else tr("Pitch {1}", pitchSaid(pitch)), if (speed == 100) null else tr("Speed {1}", speedSaid(speed)), sideSaid.takeIf { side != 0 }).joinToString(", ").ifEmpty { SoundPreset.Flat.label }
    val eqSaid: String get() = if (free) tr("Your own curve") else SoundPreset.of(bands)?.label ?: tr("Your own equaliser")
    val sideSaid: String get() = if (side == 0) tr("In the middle") else if (side < 0) tr("Left {1}%", -side) else tr("Right {1}%", side)
    companion object {
        /** The middle of each band. */ val HZ = listOf(31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000)
        val FLAT = List(10) { 0 }; const val MOST = 12; const val NAME = 40
        /** "+3", "−2", "0". */ fun pitchSaid(p: Int) = if (p > 0) "+$p" else if (p < 0) "−${-p}" else "0"
        val SPEEDS = 50..200
        /** The nearest of the steps there are, five hundredths each. */ fun paced(x: Int) = ((x + 2) / 5 * 5).coerceIn(SPEEDS)
        fun speedSaid(x: Int) = speedLabel(x / 100f)
        fun hzSaid(i: Int) = HZ[i].let { if (it >= 1000) "${it / 1000}k" else "$it" }
    }
}

/** Which sound is on, on this device alone: earbuds and a television want different ones. Off, songs play as they are, and what was set is kept. */
@Serializable @Immutable data class SoundNow(val on: Boolean = false, val sound: SongSound = SongSound()) { val plays: SongSound? get() = sound.takeIf { on && !it.plain } }

/** Its effects as the sound goes through them, each with how strong it is, 0 to 1. */
internal val SongSound.path: List<Pair<SoundEffect, Float>> get() = effects.map { it.kind!! to it.strong / 100f }.sortedBy { SoundEffect.PATH.indexOf(it.first) }

/** How fast the song goes, its pitch with it, as a tape's: 1 as it is. */
val SongSound.tape: Float get() = path.firstNotNullOfOrNull { (e, k) -> when (e) { SoundEffect.Slowed -> 1f - .3f * k; SoundEffect.SpedUp -> 1f + .4f * k; SoundEffect.Dreamy -> 1f - .22f * k; else -> null } } ?: 1f

/** How fast the person set it, the pitch kept: 1 as it is. */
val SongSound.quick: Float get() = speed / 100f

/** How much higher it is than it was made, its tape's with it: 2 is an octave. */
val SongSound.higher: Float get() = tape * 2.0.pow(pitch / 12.0).toFloat()

/**
 * How fast and how high mpv plays it, at [rate] of its own. Slowed or sped up as a tape is, the pitch goes with it, and mpv is not to keep
 * it; but where the person set a pitch or a speed as well, it keeps it and is told how high.
 */
fun SongSound?.mpvPace(rate: Float = 1f): List<Pair<String, String>> { val tape = this?.tape ?: 1f; val high = this?.higher ?: 1f; val quick = this?.quick ?: 1f; val own = high != tape || quick != 1f
    return listOf("audio-pitch-correction" to if (tape == 1f || own) "yes" else "no", "pitch" to (if (own) high else 1f).toString(), "speed" to (rate * tape * quick).toString()) }

/** One of a filter's five numbers (Robert Bristow-Johnson's), as FFmpeg makes them. */
internal class SoundBiquad(val b0: Double, val b1: Double, val b2: Double, val a1: Double, val a2: Double) {
    /** How much louder [hz] comes out, 1 for the same. */
    fun at(hz: Double, rate: Int): Double {
        val w = 2 * PI * hz / rate; val c1 = cos(w); val c2 = cos(2 * w); val s1 = sin(w); val s2 = sin(2 * w)
        val nr = b0 + b1 * c1 + b2 * c2; val ni = b1 * s1 + b2 * s2; val dr = 1 + a1 * c1 + a2 * c2; val di = a1 * s1 + a2 * s2
        return sqrt((nr * nr + ni * ni) / (dr * dr + di * di))
    }
    companion object {
        private fun of(b0: Double, b1: Double, b2: Double, a0: Double, a1: Double, a2: Double) = SoundBiquad(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)
        /** [wide] octaves round [hz]. */
        fun band(hz: Double, db: Double, rate: Int, wide: Double = 1.0): SoundBiquad { val a = 10.0.pow(db / 40); val w = 2 * PI * hz / rate; val al = sin(w) * sinh(ln(2.0) / 2 * wide * w / sin(w)); val c = cos(w); return of(1 + al * a, -2 * c, 1 - al * a, 1 + al / a, -2 * c, 1 - al / a) }
        fun low(hz: Double, rate: Int): SoundBiquad { val w = 2 * PI * hz / rate; val al = sin(w) / (2 * .707); val c = cos(w); return of((1 - c) / 2, 1 - c, (1 - c) / 2, 1 + al, -2 * c, 1 - al) }
        fun high(hz: Double, rate: Int): SoundBiquad { val w = 2 * PI * hz / rate; val al = sin(w) / (2 * .707); val c = cos(w); return of((1 + c) / 2, -(1 + c), (1 + c) / 2, 1 + al, -2 * c, 1 - al) }
        fun lowShelf(hz: Double, db: Double, rate: Int): SoundBiquad {
            val a = 10.0.pow(db / 40); val w = 2 * PI * hz / rate; val c = cos(w); val al = sin(w) / 2 * sqrt(2.0); val s = 2 * sqrt(a) * al
            return of(a * ((a + 1) - (a - 1) * c + s), 2 * a * ((a - 1) - (a + 1) * c), a * ((a + 1) - (a - 1) * c - s), (a + 1) + (a - 1) * c + s, -2 * ((a - 1) + (a + 1) * c), (a + 1) + (a - 1) * c - s)
        }
    }
}

/** What its equaliser does over what is heard, in dB: [n] places from 20 Hz to 20 kHz, each octave as wide as the next. */
fun SongSound.curve(n: Int = 101): List<Double> {
    val all = rises.map { (hz, db, wide) -> SoundBiquad.band(hz.toDouble(), db.toDouble(), 48_000, wide) }
    return List(n) { i -> val hz = 20 * 1000.0.pow(i / (n - 1.0)); 20 * log10(all.fold(1.0) { x, b -> x * b.at(hz, 48_000) }) }
}
/** How much the whole is turned down before the equaliser, in dB (0 or less): half its loudest rise; what still goes over, the limiter holds. */
internal fun SongSound.room(): Double = if (flat) 0.0 else -curve().max().coerceAtLeast(0.0) / 2
/** How loud each side is, 0 to 1: to one side, the other is turned down. */
internal val SongSound.sides: Pair<Float, Float> get() = (1 - side.coerceAtLeast(0) / 100f) to (1 - (-side).coerceAtLeast(0) / 100f)

/** The numbers both ways of playing it share, by how strong it is. */
internal object SoundDials {
    /** Late night. */ fun shelf(k: Float) = -(3 + 9.0 * k); fun ratio(k: Float) = 2 + 4.0 * k; fun lift(k: Float) = 1 + 1.6 * k; const val OVER = .1
    /** Wobbles: how often a second, and how far (FFmpeg's vibrato: a share of 5 ms). */ const val WOW = .9; const val FLUTTER = 6.5; const val SWAY = .35
    fun wow(k: Float) = .05 + .2 * k; fun flutter(k: Float) = .008 + .02 * k; fun sway(k: Float) = .15 + .35 * k
    fun tapeTop(k: Float) = 11_000 - 6_000.0 * k; fun hiss(k: Float) = .002 + .008 * k
    fun radioLow(k: Float) = 250 + 250.0 * k; fun radioTop(k: Float) = 5_000 - 2_200.0 * k; fun crackle(k: Float) = .002 + .008 * k
    fun waterTop(k: Float) = 1_500 - 1_050.0 * k
    /** A hall: two rows of echoes, the second of the first's, so there are many (ms, and how loud of 1). */
    val near = listOf(23, 37, 53, 71); val far = listOf(97, 149, 211, 307); val nearBy = listOf(.7, .6, .5, .42); val farBy = listOf(.55, .42, .3, .2)
    fun wet(k: Float) = .1 + .55 * k; const val WET_LOW = 180.0; const val WET_TOP = 4_500.0
    fun turns(k: Float) = .07 + .07 * k; fun turned(k: Float) = .45 + .55 * k
    fun apart(k: Float) = 1 + 1.2 * k
    const val SUNG_ABOVE = 180.0; const val LIMIT = .97
}

private fun n(x: Double): String { val m = (abs(x) * 10_000).roundToLong(); return (if (x < 0 && m > 0) "-" else "") + m / 10_000 + "." + (m % 10_000).toString().padStart(4, '0') }

/** All of mpv's `af` for songs: [f]'s listening for silence and evening out, then [s]. */
fun mpvPath(f: MusicFlow, s: SongSound?): String = listOfNotNull("@quiet:lavfi=[silencedetect=n=${SongLevel.SILENT}dB:d=0.7]".takeIf { f.trim },
    "@even:lavfi=[dynaudnorm=f=500:g=15:p=0.95:m=${SongLevel.MOST}:r=${SongLevel.LOUD}]".takeIf { f.even }, s?.mpvFilters()?.ifEmpty { null }).joinToString(",")

/** mpv's `af` for this sound: one graph of FFmpeg's filters, "" for none. How fast it goes is mpv's own speed ([tape]). */
fun SongSound.mpvFilters(): String {
    val d = SoundDials; val steps = ArrayList<String>()
    if (!flat) { steps += "volume=" + n(room()) + "dB"; for ((hz, db, wide) in rises) steps += "equalizer=f=$hz:t=o:w=${n(wide)}:g=$db" }
    val both = "aformat=channel_layouts=stereo"; val one = "pan=stereo|c0=0.5*c0+0.5*c1|c1=0.5*c0+0.5*c1"
    // FFmpeg's vibrato starts with whatever lay in the memory it was given: its first 5 ms (10 of two) can be a blast, or no number at all,
    // which the filters after it would hold on to for the whole song. They are silence instead, each time the song starts or is moved in.
    val hush = "aeval='if(lt(n,s*0.012),0,val(ch))':c=same"
    fun noise(colour: String, loud: Double) = "anoisesrc=c=$colour:a=${n(loud)}:r=48000,$both"
    for ((e, k) in path) {
        // Each one's own names for what it splits: several may be in one graph.
        val a = "a${e.ordinal}"; val b = "b${e.ordinal}"; val c = "c${e.ordinal}"; val f = "d${e.ordinal}"; val sum = "amix=inputs=2:duration=first:normalize=0"
        when (e) {
            SoundEffect.LateNight -> steps += listOf(both, "lowshelf=f=120:t=q:w=0.707:g=${n(d.shelf(k))}", "acompressor=threshold=${n(d.OVER)}:ratio=${n(d.ratio(k))}:attack=20:release=400:makeup=${n(d.lift(k))}")
            SoundEffect.SingIt -> steps += listOf(both, "asplit[$a][$b];[$b]$one,lowpass=f=${n(d.SUNG_ABOVE)},volume=${n(k.toDouble())}[$c];" +
                "[$a]pan=stereo|c0=${n(1 - .5 * k)}*c0-${n(.5 * k)}*c1|c1=${n(.5 * k)}*c0+${n(1 - 1.5 * k)}*c1[$f];[$f][$c]$sum,volume=${n(1 + .5 * k)}".replace("+-", "-"))
            SoundEffect.OldTape -> steps += listOf(both, "vibrato=f=${n(d.WOW)}:d=${n(d.wow(k))}", "vibrato=f=${n(d.FLUTTER)}:d=${n(d.flutter(k))}", hush, "highpass=f=60", "lowpass=f=${n(d.tapeTop(k))}[$a];${noise("pink", d.hiss(k))}[$b];[$a][$b]$sum")
            SoundEffect.BigHall, SoundEffect.Dreamy -> steps += listOf(both, "asplit[$a][$b];[$b]aecho=0.001:1:${d.near.joinToString("|")}:${d.nearBy.joinToString("|", transform = ::n)},aecho=0.6:1:${d.far.joinToString("|")}:${d.farBy.joinToString("|", transform = ::n)},highpass=f=${n(d.WET_LOW)},lowpass=f=${n(d.WET_TOP)},volume=${n(d.wet(k))}[$c];[$a][$c]$sum")
            SoundEffect.RoundHead -> steps += listOf(both, "apulsator=mode=sine:hz=${n(d.turns(k))}:amount=${n(d.turned(k))}:offset_l=0:offset_r=0.5")
            SoundEffect.OldRadio -> steps += listOf(both, one, "highpass=f=${n(d.radioLow(k))}", "highpass=f=${n(d.radioLow(k))}", "lowpass=f=${n(d.radioTop(k))}", "volume=1.6[$a];${noise("white", d.crackle(k))}[$b];[$a][$b]$sum")
            SoundEffect.Underwater -> steps += listOf(both, "lowpass=f=${n(d.waterTop(k))}", "lowpass=f=${n(d.waterTop(k))}", "vibrato=f=${n(d.SWAY)}:d=${n(d.sway(k))}", hush, "volume=1.4")
            SoundEffect.Wide -> steps += listOf(both, "extrastereo=m=${n(d.apart(k))}:c=0")
            SoundEffect.BothEars -> steps += listOf(both, one)
            SoundEffect.Slowed, SoundEffect.SpedUp -> {}
        }
    }
    if (side != 0) sides.let { (l, r) -> steps += listOf(both, "pan=stereo|c0=${n(l.toDouble())}*c0|c1=${n(r.toDouble())}*c1") }
    if (steps.isEmpty()) return ""
    val graph = (steps + "alimiter=limit=${n(d.LIMIT)}:level=0:attack=3:release=80:latency=1").joinToString(",")
    // Its length said before it: nothing in it is read as mpv's own.
    return "lavfi=graph=%${graph.length}%$graph"
}

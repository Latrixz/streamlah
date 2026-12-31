package com.streamlah

import androidx.compose.runtime.Immutable
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/**
 * Anime upscaling: Anime4K's shaders (bloc97, MIT, `files/anime4k`), which sharpen anime's lines and draw a small video larger
 * as if it had been made so. An iPhone's mpv reads them as they are; Android's player has no mpv, so [MpvHooks] reads mpv's
 * shader format into passes of its own and [AndroidUpscale] draws them. A computer's mpv, which otherwise makes its pictures on the
 * processor, makes them on the graphics chip while they are on (`OffscreenGl`, a Mac's, Windows' and Linux's; not where OpenGL is drawn by the processor), and they are read back.
 */
enum class Upscale(val word: String, /** What it mends, on its card. */ val about: String, /** Anime4K's own name of the mode. */ val letter: String,
    /** Anime4K's files in the order mpv is given them: the small networks, light enough for most phones; and Anime4K's own "Fast" list of the mode, for a stronger graphics chip. */
    private val light: List<String>, private val best: List<String>) {
    Off("Off", "As the video is", "", emptyList(), emptyList()),
    A("Crisp", "Blurry lines", "A", listOf("Restore_CNN_S", "Upscale_CNN_x2_S"), listOf("Restore_CNN_M", "Upscale_CNN_x2_M", "AutoDownscalePre_x2", "AutoDownscalePre_x4", "Upscale_CNN_x2_S")),
    B("Gentle", "Light blur, halos", "B", listOf("Restore_CNN_Soft_S", "Upscale_CNN_x2_S"), listOf("Restore_CNN_Soft_M", "Upscale_CNN_x2_M", "AutoDownscalePre_x2", "AutoDownscalePre_x4", "Upscale_CNN_x2_S")),
    C("Clean", "Grain and noise", "C", listOf("Upscale_Denoise_CNN_x2_S"), listOf("Upscale_Denoise_CNN_x2_M", "AutoDownscalePre_x2", "AutoDownscalePre_x4", "Upscale_CNN_x2_S")),
    AA("Extra crisp", "Very blurry", "A+A", listOf("Restore_CNN_S", "Upscale_CNN_x2_S", "Restore_CNN_S"), listOf("Restore_CNN_M", "Upscale_CNN_x2_M", "Restore_CNN_S", "AutoDownscalePre_x2", "AutoDownscalePre_x4", "Upscale_CNN_x2_S"));
    val label get() = tr(word)
    fun files(best: Boolean) = (if (best) this.best else light).let { if (it.isEmpty()) it else listOf("Clamp_Highlights") + it }
    /** The one small network that draws larger: all there is on [Upscaling.least], between [MpvHooks.LEAST_FIRST] and [MpvHooks.LEAST_LAST]. */
    val least get() = light.filter { it.startsWith("Upscale") }
    /**
     * This mode without a network ([Upscaling.simple]), [MpvHooks.simple]'s numbers: how much crisper, how much of the grain where nothing is drawn is
     * smoothed away, between which contrasts a line begins to be one, and how far past the colours beside it a line may go.
     */
    val simple get() = when (this) {
        Off -> emptyList(); A -> listOf(1.4f, 0f, .02f, .10f, .06f); B -> listOf(.8f, 0f, .02f, .10f, .03f)
        C -> listOf(1.2f, .8f, .05f, .16f, .04f); AA -> listOf(2.4f, 0f, .02f, .10f, .12f)
    }
}

/**
 * Anime upscaling as this device has it: its mode, the larger networks ([best]), the small, or for a weak chip the least there is ([least]), or lighter still, no network but one pass ([simple], a kind of [least]: the person sees Lightest), how much of it is seen ([strength], hundredths:
 * the rest is the video as it is), and whether it is on: turned off, the mode is kept. Kept as one word ("A", "C best 85 off", "A least"); before there were
 * modes it was "Fast" or "Quality", which are Crisp's two.
 */
@Serializable(with = UpscalingWord::class) @Immutable
data class Upscaling(val mode: Upscale = Upscale.Off, val best: Boolean = false, val strength: Int = 100, val on: Boolean = true, val least: Boolean = false, val simple: Boolean = false) {
    val drawn get() = on && mode != Upscale.Off
    val files get() = if (simple) emptyList() else if (least) mode.least else mode.files(best)
    fun word() = (listOf(mode.name) + listOfNotNull("best".takeIf { best }, "least".takeIf { least }, "simple".takeIf { simple }, strength.takeIf { it != 100 }?.toString(), "off".takeIf { !on })).joinToString(" ")
    companion object {
        fun of(word: String): Upscaling = when (word) {
            "Fast" -> Upscaling(Upscale.A); "Quality" -> Upscaling(Upscale.A, best = true)
            else -> word.split(' ').let { w -> Upscaling(Upscale.entries.firstOrNull { it.name == w[0] } ?: Upscale.Off, "best" in w, (w.firstNotNullOfOrNull { it.toIntOrNull() } ?: 100).coerceIn(0, 100), "off" !in w, "least" in w && "best" !in w, "simple" in w && "least" in w && "best" !in w) }
        }
    }
}
object UpscalingWord : KSerializer<Upscaling> {
    override val descriptor = PrimitiveSerialDescriptor("com.streamlah.Upscaling", PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: Upscaling) = encoder.encodeString(value.word())
    override fun deserialize(decoder: Decoder) = Upscaling.of(decoder.decodeString())
}

object Anime4K {
    /** What it is drawn over unless every video is asked for: anime and cartoons, as their sources say. */
    fun drawnOver(type: String?) = type in setOf("Anime", "AnimeMovie", "OVA", "Cartoon")
    private val texts = mutableMapOf<String, String>()
    /** The shaders' text for [u], read once from the app's files. One used twice is another file to mpv the second time, as Anime4K asks. */
    suspend fun load(u: Upscaling): List<String> { if (u.simple) return if (u.mode == Upscale.Off) emptyList() else listOf(MpvHooks.simple(u.mode)); val seen = mutableSetOf<String>(); return u.files.map { f -> text(f).let { if (seen.add(f)) it else "$it\n// again\n" } }.let { if (u.least && it.isNotEmpty()) listOf(MpvHooks.LEAST_FIRST) + it + MpvHooks.LEAST_LAST else it } }
    private suspend fun text(f: String) = texts[f] ?: com.streamlah.res.Res.readBytes("files/anime4k/Anime4K_$f.glsl").decodeToString().also { texts[f] = it }

    /**
     * [shaders] as mpv is given them where not all of it is seen: the video kept before them, and mixed back in after them ([strength] of 1 is all
     * theirs), all of it left of [cut] (0 to 1 across the video; below 0, nowhere). Whole and uncompared, they are given alone.
     */
    fun mixed(shaders: List<String>, strength: Float, cut: Float, /** Both given as it is drawn ([LiveDials]). */ live: Boolean = false): List<String> = if (shaders.isEmpty() || strength >= 1f && cut < 0f) shaders else
        listOf("//!HOOK MAIN\n//!BIND HOOKED\n//!SAVE SLPLAIN\n//!DESC Streamlah, the video as it is\nvec4 hook() { return HOOKED_tex(HOOKED_pos); }\n") + shaders +
            "//!HOOK MAIN\n//!BIND HOOKED\n//!BIND SLPLAIN\n//!DESC Streamlah, how much is seen\n${if (live) "uniform highp vec4 ${LiveDials.SEEN};\n" else ""}vec4 hook() { return mix(SLPLAIN_tex(SLPLAIN_pos), HOOKED_tex(HOOKED_pos), HOOKED_pos.x < ${if (live) "${LiveDials.SEEN}.w" else EffectShader.said(cut)} ? 0.0 : ${if (live) "${LiveDials.SEEN}.z" else EffectShader.said(strength)}); }\n"
}

/** The upscaling this device draws: the one chosen, or where no network fits its memory and its chip ([Platform.upscalesSimply]) that mode in one pass. */
fun Store.upscaling(): Upscaling = prefs.upscale.let { if (platform.upscalesSimply) it.copy(best = false, least = true, simple = true) else it }

/** Upscaling is on, and is for a video of [type]. */
@androidx.compose.runtime.Composable
fun upscaledHere(type: String?): Boolean { val s = LocalStore.current; return s.platform.upscales && s.prefs.upscale.drawn && (s.prefs.upscaleAll || Anime4K.drawnOver(type)) }

/** [player] given the upscaling chosen, over a video of [type] or over every one. */
@androidx.compose.runtime.Composable
fun UpscaleDrawn(player: Player, type: String?) {
    val store = LocalStore.current; val up = store.upscaling()
    val drawn = upscaledHere(type)
    androidx.compose.runtime.LaunchedEffect(player, up.strength) { player.upscaleBy(up.strength / 100f) }
    androidx.compose.runtime.LaunchedEffect(player, drawn, up.mode, up.best, up.least, up.simple) { player.upscale(if (drawn) runCatching { Anime4K.load(up) }.getOrDefault(emptyList()) else emptyList()) }
}

/**
 * mpv's user shaders (`//!HOOK`, `//!BIND`, `//!SAVE`, `//!WIDTH`, `//!HEIGHT`, `//!WHEN`) read into passes, and laid out for a
 * video of a size shown at another ([plan]): which passes run, how large each draws, and which texture each reads and writes.
 * Only what Anime4K uses: hooks on MAIN, and PREKERNEL after them as mpv does (there's no scaling between them here).
 */
object MpvHooks {
    class Pass(val hook: String, val binds: List<String>, val save: String?, val width: String?, val height: String?, val whenDrawn: String?, val body: String) {
        /** Every name it may read: what it hooks is HOOKED and its own name too (MAIN), bound or not, as in mpv. */
        val names get() = (listOf("HOOKED", hook) + binds).distinct()
    }

    fun parse(text: String): List<Pass> {
        val out = mutableListOf<Pass>()
        var head = mutableMapOf<String, MutableList<String>>(); val body = StringBuilder(); var open = false
        fun close() {
            if (open && head["HOOK"] != null) out += Pass(head["HOOK"]!!.first(), head["BIND"].orEmpty(), head["SAVE"]?.first(), head["WIDTH"]?.first(), head["HEIGHT"]?.first(), head["WHEN"]?.first(), body.toString())
            head = mutableMapOf(); body.clear(); open = false
        }
        for (line in text.lines()) {
            if (line.startsWith("//!")) {
                // A pass's lines of //! come together: one after its code begins a new pass.
                if (open && body.isNotBlank()) close()
                open = true
                val words = line.removePrefix("//!").trim()
                val key = words.substringBefore(' '); val rest = words.substringAfter(' ', "").trim()
                head.getOrPut(key) { mutableListOf() } += rest
            } else if (open) body.appendLine(line)
        }
        close()
        return out
    }

    /** mpv's sums, written backwards: `OUTPUT.w MAIN.w / 1.2 >`. Sizes by [size] (name, 'w' or 'h'); a name not known is 0. */
    fun sum(expr: String, size: (String, Char) -> Float): Float {
        val stack = ArrayDeque<Float>()
        for (t in expr.trim().split(Regex("\\s+"))) {
            if (t.isEmpty()) continue
            val n = t.toFloatOrNull()
            when {
                n != null -> stack.addLast(n)
                t.length == 1 && t[0] in "+-*/<>=" -> {
                    val b = stack.removeLastOrNull() ?: 0f; val a = stack.removeLastOrNull() ?: 0f
                    stack.addLast(when (t[0]) { '+' -> a + b; '-' -> a - b; '*' -> a * b; '/' -> if (b == 0f) 0f else a / b; '<' -> if (a < b) 1f else 0f; '>' -> if (a > b) 1f else 0f; else -> if (a == b) 1f else 0f })
                }
                t == "!" -> stack.addLast(if ((stack.removeLastOrNull() ?: 0f) == 0f) 1f else 0f)
                '.' in t -> { val name = t.substringBeforeLast('.'); val part = t.substringAfterLast('.'); stack.addLast(size(name, if (part.startsWith("w")) 'w' else 'h')) }
                else -> stack.addLast(0f)
            }
        }
        return stack.lastOrNull() ?: 0f
    }

    /** A texture: 0 is the video as it comes. */
    class Slot(val w: Int, val h: Int)
    /** A pass drawn [w]×[h] into slot [out], each name it reads at its slot ([reads]: HOOKED among them). */
    class Step(val pass: Int, val w: Int, val h: Int, val out: Int, val reads: List<Pair<String, Int>>)
    class Plan(val steps: List<Step>, val slots: List<Slot>, val result: Int, /** How many of the last steps are drawn as one, straight into what is shown ([glesLast]). */ val last: Int) {
        val w get() = slots[result].w
        val h get() = slots[result].h
        /** The steps drawn into textures of their own, before the last. */
        val before get() = steps.dropLast(last)
        /** Read only by passes of its own size, each at its pixels' middles: nothing is ever blended between them, which costs a weak chip twice as much. */
        fun exact(slot: Int) = exact[slot]
        private val exact = slots.indices.map { slot -> steps.all { s -> s.reads.none { it.second == slot } || s.w == slots[slot].w && s.h == slots[slot].h } }
    }

    private const val PLAIN = "vec4 hook() { return HOOKED_tex(HOOKED_pos); }"
    /**
     * The lightest way ([Upscaling.least]), for a weak chip: the network sees the video at half the size it is shown, 540 lines at most, and
     * [LEAST_LAST] adds only what it drew sharper to the whole video, which so loses nothing. At 1080p a quarter of the pixels, through
     * half of the passes.
     */
    const val LEAST_FIRST = "//!HOOK MAIN\n//!BIND HOOKED\n//!SAVE SLWHOLE\n//!DESC Streamlah, the whole video\n$PLAIN\n" +
        "//!HOOK MAIN\n//!BIND HOOKED\n//!WIDTH OUTPUT.w 2 /\n//!HEIGHT OUTPUT.h 2 /\n//!WHEN OUTPUT.h 1100 < MAIN.h OUTPUT.h 1.9 / > * MAIN.h 1100 < *\n//!DESC Streamlah, half as large as shown\n$PLAIN\n" +
        "//!HOOK MAIN\n//!BIND HOOKED\n//!WIDTH MAIN.w 540 * MAIN.h /\n//!HEIGHT 540\n//!WHEN OUTPUT.h 1100 > MAIN.h 560 > * MAIN.h 1100 < *\n//!DESC Streamlah, 540 lines\n$PLAIN\n" +
        "//!HOOK MAIN\n//!BIND HOOKED\n//!SAVE SLSMALL\n//!DESC Streamlah, what the network sees\n$PLAIN\n"
    const val LEAST_LAST = "//!HOOK MAIN\n//!BIND HOOKED\n//!BIND SLWHOLE\n//!BIND SLSMALL\n//!DESC Streamlah, what is sharper added\nvec4 hook() { return SLWHOLE_tex(HOOKED_pos) + HOOKED_tex(HOOKED_pos) - SLSMALL_tex(HOOKED_pos); }\n"

    /**
     * Lighter still ([Upscaling.simple]), for a chip or a memory no network fits: one pass of five reads and nothing kept between, drawn as large as
     * the video is shown, twice its size at most. Lines are made crisper, never past the colours beside them by more than a little, so they get no
     * halos; where hardly anything is drawn it is left as it is, or its grain smoothed ([Upscale.simple]).
     */
    fun simple(mode: Upscale): String {
        val (how, smooth, from, to, over) = mode.simple.map { EffectShader.said(it) }
        val body = "vec4 hook() {\n    vec4 c = HOOKED_tex(HOOKED_pos);\n" +
            "    vec3 n = HOOKED_texOff(vec2(0.0, -1.0)).rgb; vec3 s = HOOKED_texOff(vec2(0.0, 1.0)).rgb; vec3 w = HOOKED_texOff(vec2(-1.0, 0.0)).rgb; vec3 e = HOOKED_texOff(vec2(1.0, 0.0)).rgb;\n" +
            "    vec3 lo = min(c.rgb, min(min(n, s), min(w, e))); vec3 hi = max(c.rgb, max(max(n, s), max(w, e))); vec3 near = (n + s + w + e) * 0.25;\n" +
            "    float span = dot(hi - lo, vec3(0.299, 0.587, 0.114));\n" +
            "    vec3 crisp = clamp(c.rgb + (c.rgb - near) * $how, lo - span * $over, hi + span * $over);\n" +
            "    return vec4(clamp(mix(mix(c.rgb, near, $smooth), crisp, smoothstep($from, $to, span)), 0.0, 1.0), c.a);\n}\n"
        return "$SIMPLE\n//!HOOK MAIN\n//!BIND HOOKED\n//!WIDTH OUTPUT.w\n//!HEIGHT OUTPUT.h\n//!WHEN OUTPUT.w NATIVE.w 2 * <\n//!DESC Streamlah, crisper lines\n$body" +
            "//!HOOK MAIN\n//!BIND HOOKED\n//!WIDTH NATIVE.w 2 *\n//!HEIGHT NATIVE.h 2 *\n//!WHEN OUTPUT.w NATIVE.w 2 * < !\n//!DESC Streamlah, crisper lines, twice as large\n$body"
    }
    private const val SIMPLE = "// Streamlah, one pass"
    /** [shaders] see to the size they are drawn at themselves: no [SHOWN_FIRST] before them. */
    fun sized(shaders: List<String>) = LEAST_FIRST in shaders || shaders.any { it.startsWith(SIMPLE) }

    /**
     * A video larger than it is shown made as large as that first (1080p on a phone's 720p screen: under half the pixels for every
     * pass after it). What the networks would draw finer than the screen's own pixels nobody sees.
     */
    const val SHOWN_FIRST = "//!HOOK MAIN\n//!BIND HOOKED\n//!WIDTH OUTPUT.w\n//!HEIGHT OUTPUT.h\n//!WHEN OUTPUT.w MAIN.w 0.9 * <\n//!DESC Streamlah, as large as it is shown\nvec4 hook() { return HOOKED_tex(HOOKED_pos); }\n"

    /**
     * The passes as they run for a video [inW]×[inH] shown [outW]×[outH]. A pass draws into a slot of its own, never one it reads;
     * a slot no name holds any more is drawn into again by a later pass of its size, so a frame needs only a few.
     */
    fun plan(passes: List<Pass>, inW: Int, inH: Int, outW: Int, outH: Int): Plan {
        val slots = mutableListOf(Slot(inW, inH))
        val named = mutableMapOf("MAIN" to 0)
        val free = mutableListOf<Int>()
        val steps = mutableListOf<Step>()
        fun sizeOf(name: String, part: Char): Float = when (name) {
            "OUTPUT" -> if (part == 'w') outW.toFloat() else outH.toFloat()
            "NATIVE" -> if (part == 'w') inW.toFloat() else inH.toFloat()
            else -> named[if (name == "HOOKED" || name == "PREKERNEL") "MAIN" else name]?.let { if (part == 'w') slots[it].w.toFloat() else slots[it].h.toFloat() } ?: 0f
        }
        val order = passes.withIndex().filter { it.value.hook == "MAIN" } + passes.withIndex().filter { it.value.hook == "PREKERNEL" }
        for ((i, p) in order) {
            if (p.whenDrawn != null && sum(p.whenDrawn) { n, c -> sizeOf(n, c) } == 0f) continue
            val main = named.getValue("MAIN")
            // Only kept by another name: it is that texture, and nothing needs drawing.
            if (p.body.trim() == PLAIN && p.width == null && p.height == null && p.save != null && p.save !in setOf("MAIN", "HOOKED", "PREKERNEL")) { named[p.save] = main; continue }
            val w = p.width?.let { kotlin.math.round(sum(it) { n, c -> sizeOf(n, c) }).toInt() } ?: slots[main].w
            val h = p.height?.let { kotlin.math.round(sum(it) { n, c -> sizeOf(n, c) }).toInt() } ?: slots[main].h
            if (w <= 0 || h <= 0) continue
            val reads = p.names.mapNotNull { n ->
                when (n) { "HOOKED", "PREKERNEL" -> n to main; "NATIVE" -> n to 0; else -> named[n]?.let { n to it } }
            }
            val taken = reads.map { it.second }.toSet()
            val out = free.firstOrNull { slots[it].w == w && slots[it].h == h && it !in taken }?.also { free.remove(it) } ?: slots.size.also { slots += Slot(w, h) }
            steps += Step(i, w, h, out, reads)
            val save = p.save?.takeIf { it != "HOOKED" && it != "PREKERNEL" } ?: "MAIN"
            named[save] = out
            // Slots no name holds any more are free for later passes (never the video's own).
            val held = named.values.toSet()
            for (s in 1 until slots.size) if (s !in held && s !in free) free += s
        }
        return Plan(steps, slots, named.getValue("MAIN"), together(passes, steps))
    }

    /** The last step, and the one before it where the last reads what that drew only at its own pixel: they are drawn as one. */
    private fun together(passes: List<Pass>, steps: List<Step>): Int {
        if (steps.size < 2) return steps.size
        val last = steps[steps.size - 1]; val prev = steps[steps.size - 2]
        val names = last.reads.filter { it.second == prev.out }.map { it.first }
        if (names.isEmpty() || last.w != prev.w || last.h != prev.h) return 1
        val n = names.joinToString("|"); val rest = passes[last.pass].body.replace(Regex("\\b($n)_tex\\(\\w+_pos\\)"), "")
        return if (Regex("\\b($n)_tex(Off)?\\b").containsMatchIn(rest)) 1 else 2
    }

    private val MACRO = Regex("""#define (go_\d+)\(x_off, y_off\) (.*)""")
    private val MACRO_READ = Regex("""(\w+)_texOff\(vec2\(x_off, y_off\)\)""")
    private val MACRO_USED = Regex("""\b(go_\d+)\((-?\d)\.0, (-?\d)\.0\)""")
    /**
     * A network's pass reads its nine neighbours twice, for what is above 0 and what is below, and not every phone's driver sees that they are
     * the same: each is read once, first, at a place the chip works out by itself (`_near`).
     */
    private fun readOnce(body: String): String {
        val macros = MACRO.findAll(body).associate { it.groupValues[1] to it.groupValues[2] }
        if (macros.isEmpty() || macros.values.any { !MACRO_READ.containsMatchIn(it) }) return body
        val read = LinkedHashMap<String, String>()
        val said = MACRO_USED.replace(body) { u ->
            val (m, x, y) = u.destructured
            macros[m]?.let { e -> MACRO_READ.replace(e) { r -> read.getOrPut("${r.groupValues[1]}_near($x, $y)") { "near_${read.size}" } } } ?: u.value
        }
        return said.replaceFirst("vec4 hook() {", "vec4 hook() {\n" + read.entries.joinToString("\n") { "    vec4 ${it.value} = ${it.key};" })
    }

    /** Colours and the networks' numbers in half floats, as the textures keep them: twice as quick on a phone's chip. Places stay whole floats. */
    private const val GLES_HEAD = "#version 300 es\nprecision mediump float;\nprecision mediump sampler2D;\nin highp vec2 at;\nout vec4 drawn;\n"

    /** What a pass reads, each name a sampler `<as><name>_raw` and its size `<as><name>_size`, all at `at`; [made] are drawn by the pass before in the same shader. */
    private fun StringBuilder.names(p: Pass, `as`: String = "", made: Set<String> = emptySet()) {
        for (n in p.names) {
            appendLine("#define ${n}_pos at")
            if (n in made) { appendLine("#define ${n}_tex(pos) made"); continue }
            appendLine("uniform sampler2D $`as`${n}_raw;")
            appendLine("uniform highp vec2 $`as`${n}_size;")
            if (`as`.isNotEmpty()) appendLine("#define ${n}_size $`as`${n}_size")
            appendLine("#define ${n}_pt (vec2(1.0) / $`as`${n}_size)")
            appendLine("#define ${n}_tex(pos) texture($`as`${n}_raw, pos)")
            appendLine("#define ${n}_texOff(off) ${n}_tex(at + ${n}_pt * (off))")
            appendLine("#define ${n}_near(x, y) textureOffset($`as`${n}_raw, at, ivec2(x, y))")
        }
    }

    /** A pass as OpenGL ES 3's fragment shader: each name read is a sampler `<name>_raw`, its size `<name>_size`, all at `at`. */
    fun gles(p: Pass): String = buildString {
        append(GLES_HEAD); names(p)
        appendLine(readOnce(p.body))
        appendLine("void main() { drawn = hook(); }")
    }

    private val DEFINED = Regex("""(?m)^\s*#define (\w+)"""); private val FUNCTION = Regex("""(?m)^\w+ (\w+)\([^)]*\)\s*\{""")
    /**
     * [plan]'s last passes ([Plan.last]) as one shader, drawn into what media3 shows: `strength` of what they make, the rest the video as it
     * came (`plain`), all of that left of `cut`. At twice the video's size a pass and its texture are most of what there is to carry to and from
     * memory, and this spares two of the three. The names of pass 0 begin with `s0_`, of pass 1 with `s1_`.
     */
    fun glesLast(passes: List<Pass>, plan: Plan): String = buildString {
        append(GLES_HEAD)
        append("uniform sampler2D plain;\nuniform float strength;\nuniform highp float cut;\nvec4 made;\n")
        val steps = plan.steps.takeLast(plan.last)
        steps.forEachIndexed { i, step ->
            val p = passes[step.pass]; val body = readOnce(p.body)
            val made = if (i == 0) emptySet() else step.reads.filter { it.second == steps[i - 1].out }.map { it.first }.toSet()
            // Each pass's words are its own: gone before the next's.
            val own = buildString { for (f in FUNCTION.findAll(body).map { it.groupValues[1] }.distinct()) appendLine("#define $f s${i}_$f"); names(p, "s${i}_", made); appendLine(body) }
            append(own)
            for (d in DEFINED.findAll(own).map { it.groupValues[1] }.distinct()) appendLine("#undef $d")
        }
        appendLine("void main() {")
        for (i in steps.indices) appendLine("    made = s${i}_hook();")
        appendLine("    drawn = mix(texture(plain, at), made, at.x < cut ? 0.0 : strength);")
        appendLine("}")
    }

    /** What every pass's vertices are: the whole texture, `at` 0 to 1 across it. */
    const val GLES_VERTEX = """#version 300 es
in vec4 corner;
out highp vec2 at;
void main() {
    gl_Position = corner;
    at = vec2(corner.x * 0.5 + 0.5, corner.y * 0.5 + 0.5);
}
"""
}

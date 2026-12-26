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
}

/**
 * Anime upscaling as this device has it: its mode, the larger networks ([best]) or the small, how much of it is seen ([strength], hundredths:
 * the rest is the video as it is), and whether it is on: turned off, the mode is kept. Kept as one word ("A", "C best 85 off"); before there were
 * modes it was "Fast" or "Quality", which are Crisp's two.
 */
@Serializable(with = UpscalingWord::class) @Immutable
data class Upscaling(val mode: Upscale = Upscale.Off, val best: Boolean = false, val strength: Int = 100, val on: Boolean = true) {
    val drawn get() = on && mode != Upscale.Off
    val files get() = mode.files(best)
    fun word() = (listOf(mode.name) + listOfNotNull("best".takeIf { best }, strength.takeIf { it != 100 }?.toString(), "off".takeIf { !on })).joinToString(" ")
    companion object {
        fun of(word: String): Upscaling = when (word) {
            "Fast" -> Upscaling(Upscale.A); "Quality" -> Upscaling(Upscale.A, best = true)
            else -> word.split(' ').let { w -> Upscaling(Upscale.entries.firstOrNull { it.name == w[0] } ?: Upscale.Off, "best" in w, (w.firstNotNullOfOrNull { it.toIntOrNull() } ?: 100).coerceIn(0, 100), "off" !in w) }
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
    suspend fun load(u: Upscaling): List<String> { val seen = mutableSetOf<String>(); return u.files.map { f -> text(f).let { if (seen.add(f)) it else "$it\n// again\n" } } }
    private suspend fun text(f: String) = texts[f] ?: com.streamlah.res.Res.readBytes("files/anime4k/Anime4K_$f.glsl").decodeToString().also { texts[f] = it }

    /**
     * [shaders] as mpv is given them where not all of it is seen: the video kept before them, and mixed back in after them ([strength] of 1 is all
     * theirs), all of it left of [cut] (0 to 1 across the video; below 0, nowhere). Whole and uncompared, they are given alone.
     */
    fun mixed(shaders: List<String>, strength: Float, cut: Float, /** Both given as it is drawn ([LiveDials]). */ live: Boolean = false): List<String> = if (shaders.isEmpty() || strength >= 1f && cut < 0f) shaders else
        listOf("//!HOOK MAIN\n//!BIND HOOKED\n//!SAVE SLPLAIN\n//!DESC Streamlah, the video as it is\nvec4 hook() { return HOOKED_tex(HOOKED_pos); }\n") + shaders +
            "//!HOOK MAIN\n//!BIND HOOKED\n//!BIND SLPLAIN\n//!DESC Streamlah, how much is seen\n${if (live) "uniform highp vec4 ${LiveDials.SEEN};\n" else ""}vec4 hook() { return mix(SLPLAIN_tex(SLPLAIN_pos), HOOKED_tex(HOOKED_pos), HOOKED_pos.x < ${if (live) "${LiveDials.SEEN}.w" else EffectShader.said(cut)} ? 0.0 : ${if (live) "${LiveDials.SEEN}.z" else EffectShader.said(strength)}); }\n"
}

/** Upscaling is on, and is for a video of [type]. */
@androidx.compose.runtime.Composable
fun upscaledHere(type: String?): Boolean { val s = LocalStore.current; return s.platform.upscales && s.prefs.upscale.drawn && (s.prefs.upscaleAll || Anime4K.drawnOver(type)) }

/** [player] given the upscaling chosen, over a video of [type] or over every one. */
@androidx.compose.runtime.Composable
fun UpscaleDrawn(player: Player, type: String?) {
    val store = LocalStore.current; val prefs = store.prefs; val up = prefs.upscale
    val drawn = upscaledHere(type)
    androidx.compose.runtime.LaunchedEffect(player, up.strength) { player.upscaleBy(up.strength / 100f) }
    androidx.compose.runtime.LaunchedEffect(player, drawn, up.mode, up.best) { player.upscale(if (drawn) runCatching { Anime4K.load(up) }.getOrDefault(emptyList()) else emptyList()) }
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
    class Plan(val steps: List<Step>, val slots: List<Slot>, val result: Int) {
        val w get() = slots[result].w
        val h get() = slots[result].h
    }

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
        return Plan(steps, slots, named.getValue("MAIN"))
    }

    /** A pass as OpenGL ES 3's fragment shader: each name read is a sampler `<name>_raw`, its size `<name>_size`, all at `at`. */
    fun gles(p: Pass): String = buildString {
        appendLine("#version 300 es")
        appendLine("precision highp float;")
        appendLine("in vec2 at;")
        appendLine("out vec4 drawn;")
        for (n in p.names) {
            appendLine("uniform sampler2D ${n}_raw;")
            appendLine("uniform vec2 ${n}_size;")
            appendLine("#define ${n}_pos at")
            appendLine("#define ${n}_pt (vec2(1.0) / ${n}_size)")
            appendLine("#define ${n}_tex(pos) texture(${n}_raw, pos)")
            appendLine("#define ${n}_texOff(off) ${n}_tex(at + ${n}_pt * (off))")
        }
        appendLine(p.body)
        appendLine("void main() { drawn = hook(); }")
    }

    /** What every pass's vertices are: the whole texture, `at` 0 to 1 across it. */
    const val GLES_VERTEX = """#version 300 es
in vec4 corner;
out vec2 at;
void main() {
    gl_Position = corner;
    at = vec2(corner.x * 0.5 + 0.5, corner.y * 0.5 + 0.5);
}
"""
    /** The last texture into media3's own: `strength` of it, the rest the video as it came (`plain`), all of that left of `cut`. */
    const val GLES_COPY = """#version 300 es
precision highp float;
in vec2 at;
out vec4 drawn;
uniform sampler2D image;
uniform sampler2D plain;
uniform float strength;
uniform float cut;
void main() { drawn = mix(texture(plain, at), texture(image, at), at.x < cut ? 0.0 : strength); }
"""
}

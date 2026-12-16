package com.streamlah

/**
 * Anime upscaling: Anime4K's shaders (bloc97, MIT, `files/anime4k`), which sharpen anime's lines and draw a small video larger
 * as if it had been made so. An iPhone's mpv reads them as they are; Android's player has no mpv, so [MpvHooks] reads mpv's
 * shader format into passes of its own and [AndroidUpscale] draws them. A computer's mpv, which otherwise makes its pictures on the
 * processor, makes them on the graphics chip while they are on (`OffscreenGl`, a Mac's, Windows' and Linux's; not where OpenGL is drawn by the processor), and they are read back.
 */
enum class Upscale(val word: String, /** Anime4K's files in the order mpv is given them. */ val files: List<String>) {
    Off("Off", emptyList()),
    /** The small networks: light enough for most phones. */
    Fast("Fast", listOf("Clamp_Highlights", "Restore_CNN_S", "Upscale_CNN_x2_S")),
    /** Anime4K's own "Mode A (Fast)", for a stronger graphics chip. */
    Quality("Best quality", listOf("Clamp_Highlights", "Restore_CNN_M", "Upscale_CNN_x2_M", "AutoDownscalePre_x2", "AutoDownscalePre_x4", "Upscale_CNN_x2_S"));
    val label get() = tr(word)
}

object Anime4K {
    /** What it is drawn over unless every video is asked for: anime and cartoons, as their sources say. */
    fun drawnOver(type: String?) = type in setOf("Anime", "AnimeMovie", "OVA", "Cartoon")
    private val texts = mutableMapOf<String, String>()
    /** The shaders' text for [u], read once from the app's files. */
    suspend fun load(u: Upscale): List<String> = u.files.map { f -> texts[f] ?: com.streamlah.res.Res.readBytes("files/anime4k/Anime4K_$f.glsl").decodeToString().also { texts[f] = it } }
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
    /** The last texture into media3's own, as it is. */
    const val GLES_COPY = """#version 300 es
precision highp float;
in vec2 at;
out vec4 drawn;
uniform sampler2D image;
void main() { drawn = texture(image, at); }
"""
}

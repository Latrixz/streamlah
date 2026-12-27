package com.streamlah

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

/**
 * A look over the whole picture as it plays, as YouTube's video effects: colours brought up in an old, faded anime, a dark
 * HDR film lifted on a screen without HDR, or a look for fun (night vision, a comic, a sketch, an old tape).
 */
enum class VideoLook(val word: String, /** Moves by itself (grain, a tape's wobble): drawn anew even while the picture holds. */ val moves: Boolean = false) {
    None("None"), Anime("Anime colours"), DeepBlack("Deep black"), Enhance("Enhance"), Vivid("Vivid"), Brighter("Brighter"), Warm("Warm"), Cool("Cool"), Mono("Black and white"), Sepia("Sepia"),
    NightVision("Night vision", true), Thermal("Thermal"), Comic("Comic book"), Sketch("Sketch"), Vhs("VHS", true), Painted("Painted");
    val label get() = tr(word)
}

/**
 * The player's look, how much of it is seen ([strength], hundredths) and its four dials, -50 to 50 each, 0 as the video is, and its [depth], 0 to 100. Kept for every video,
 * synced and backed up as the person's, with those [saved] under a name. Turned off ([on]), the choices are kept and nothing is drawn.
 */
@Serializable @Immutable
data class VideoEffects(val look: VideoLook = VideoLook.None, val brightness: Int = 0, val contrast: Int = 0, val saturation: Int = 0, val gamma: Int = 0,
    /** How much shapes and lines stand out from what is around them. */ val depth: Int = 0, val strength: Int = 100, val on: Boolean = true, val saved: List<VideoPreset> = emptyList()) {
    /** Nothing chosen: no look, the dials as the video is. */
    val plain get() = look == VideoLook.None && brightness == 0 && contrast == 0 && saturation == 0 && gamma == 0 && depth == 0
    /** The picture as it is: nothing to draw it through. */
    val none get() = !on || plain
    /** What is drawn, whatever is [saved]. */
    val drawn get() = if (none) VideoEffects() else copy(saved = emptyList())
    /** The dials as numbers for the shader: brightness added, contrast and saturation multiplied, gamma the power the colours are raised to, depth 0 to 1. */
    val dials get() = floatArrayOf(brightness / 200f, 1f + contrast / 100f, 1f + saturation / 50f, kotlin.math.exp(-gamma / 50f * kotlin.math.ln(2f)), depth / 100f)
    /** Reset: nothing chosen, those saved kept. */
    fun reset() = VideoEffects(saved = saved)
    companion object { const val STEP = 5; val RANGE = -50..50 }
}

/** A look, its dials and an upscaling mode kept under a name, to be put on together. [upscale] is [Upscaling]'s word, as this may come from another device. */
@Serializable @Immutable
data class VideoPreset(val name: String, val look: VideoLook = VideoLook.None, val brightness: Int = 0, val contrast: Int = 0, val saturation: Int = 0, val gamma: Int = 0, val depth: Int = 0, val strength: Int = 100, val upscale: String = "Off") {
    val upscaling get() = Upscaling.of(upscale)
    /** Put on over [e]: those saved stay. */
    fun over(e: VideoEffects) = e.copy(look = look, brightness = brightness, contrast = contrast, saturation = saturation, gamma = gamma, depth = depth, strength = strength, on = true)
    /** What is on now is this one. [up] null where this device has no upscaling: its part isn't asked for. */
    fun isOn(e: VideoEffects, up: Upscaling?) = e.on && over(e) == e && (up == null || up.on && up == upscaling || !up.drawn && upscaling.mode == Upscale.Off)
    companion object {
        fun of(name: String, e: VideoEffects, up: Upscaling) = VideoPreset(name, e.look, e.brightness, e.contrast, e.saturation, e.gamma, e.depth, e.strength, (if (up.drawn) up else Upscaling()).word())
        const val NAME = 40
    }
}

/**
 * How [VideoEffects] are written. A version that does not know a look threw away every setting that came with it, so one made after 1.5.0 is said as
 * one they all have ([SINCE]), its own name beside it ("newer") for those that know it; the saved ones the same.
 */
object EffectsWritten : JsonTransformingSerializer<VideoEffects>(VideoEffects.serializer()) {
    private val SINCE = listOf(VideoLook.Anime, VideoLook.DeepBlack).associate { it.name to VideoLook.Enhance.name }
    private fun each(e: JsonElement, f: (JsonObject) -> JsonObject): JsonElement = if (e !is JsonObject) e else
        f(e).let { o -> (o["saved"] as? JsonArray)?.let { all -> JsonObject(o + ("saved" to JsonArray(all.map { p -> if (p is JsonObject) f(p) else p }))) } ?: o }
    override fun transformSerialize(element: JsonElement) = each(element) { o ->
        val look = (o["look"] as? JsonPrimitive)?.content; SINCE[look]?.let { JsonObject(o + mapOf("look" to JsonPrimitive(it), "newer" to JsonPrimitive(look))) } ?: o
    }
    override fun transformDeserialize(element: JsonElement) = each(element) { o ->
        val n = (o["newer"] as? JsonPrimitive)?.content; if (n != null && VideoLook.entries.any { it.name == n }) JsonObject(o + ("look" to JsonPrimitive(n)) - "newer") else o
    }
}

/**
 * Before and after, side by side: where the line between them is, across three things ([compareAt]): the whole [video], what of it is [shown] on the
 * screen, and the player's [box] with its black beside. Left of it the video is as it is.
 */
@Immutable
data class Compare(val video: Float, val shown: Float, val box: Float, /** Where the picture begins and ends on the screen, 0 to 1 across it: the line stays between. */ val from: Float, val to: Float)

/** The line at [x] (0 to 1 across a screen [w]×[h]) over a video of [ratio] lying there by [fit] and [zoom]. */
fun compareAt(x: Float, w: Float, h: Float, ratio: Float, fit: Fit, zoom: Zoom): Compare {
    if (w <= 0f || h <= 0f) return Compare(x, x, x, 0f, 1f)
    // A shape of its own is a box in the middle, which the picture is stretched over.
    val bw = fit.shape?.let { minOf(w, h * it) } ?: w; val bh = fit.shape?.let { minOf(h, w / it) } ?: h
    val r = if (ratio > 0f) ratio else bw / bh; val here = fitHere(fit, r, bw / bh)
    val pw = when { here.stretches -> bw; here == Fit.Zoom -> maxOf(bw, bh * r); else -> minOf(bw, bh * r) }
    fun screen(px: Float) = ((px + (w - bw) / 2) / w - .5f) * zoom.scale + .5f + zoom.x
    val from = screen(maxOf(0f, (bw - pw) / 2)).coerceIn(0f, 1f); val to = screen(minOf(bw, (bw + pw) / 2)).coerceIn(0f, 1f)
    val px = ((x.coerceIn(from, to) - .5f - zoom.x) / zoom.scale + .5f) * w - (w - bw) / 2
    val left = (bw - pw) / 2
    return Compare((px - left) / pw, (px - maxOf(0f, left)) / minOf(pw, bw), px / bw, from, to)
}

/** The numbers in Streamlah's own shaders where a player can give them as it draws ([MpvCore.dials]): two uniforms of four, and depth. */
object LiveDials {
    const val LOOK = "slDials"; const val SEEN = "slSeen"; const val DEPTH = "slDepth"
    /** The four dials; the look's strength, where it is cut, upscaling's strength and where that is cut; depth. */
    fun of(e: VideoEffects, cut: Float, upscale: Float, upscaleCut: Float) = e.dials.copyOf(4) + floatArrayOf(e.strength / 100f, cut, upscale, upscaleCut, e.dials[4])
}
/** [glsl] the same but for a name in the last ([other] or not): given it, mpv draws a video held still anew, with no shader to make. */
fun nudged(glsl: List<String>, other: Boolean) = if (glsl.isEmpty() || !other) glsl else glsl.dropLast(1) + glsl.last().replace("//!DESC Streamlah", "//!DESC Again, Streamlah").replace("//!DESC StreamLah", "//!DESC Again, StreamLah")

/**
 * Each look as GLSL that the three players' graphics read alike: Skia's SkSL on a computer, mpv's own shaders on an iPhone,
 * OpenGL ES on Android. A look is `vec3 look(vec2 uv)`, reading the picture through `pic(uv)` (0 to 1 across), its pixels
 * `px` apart, `t` seconds on; `deeper` then brings out the shapes by `dep`, `adjust` applies the dials `bri`, `con`, `sat` and `gam`, and `seen` mixes and cuts ([SEEN]). Where these come from is the
 * player's own: uniforms on a computer and Android, constants on an iPhone.
 */
object EffectShader {
    /** What every look may use. [unit] is a pixel of a 720-line picture at most: a comic's dots are as large on a 4K video as on a small one. */
    const val HELPERS = """
float luma(vec3 c) { return dot(c, vec3(0.2126, 0.7152, 0.0722)); }
float hash(vec2 p) { return fract(sin(dot(p, vec2(12.9898, 78.233))) * 43758.5453); }
vec2 unit() { return px * max(1.0, 1.0 / (px.y * 720.0)); }
float edge(vec2 uv) {
    vec2 d = unit();
    float tl = luma(pic(uv + vec2(-d.x, -d.y))); float tc = luma(pic(uv + vec2(0.0, -d.y))); float tr = luma(pic(uv + vec2(d.x, -d.y)));
    float ml = luma(pic(uv + vec2(-d.x, 0.0))); float mr = luma(pic(uv + vec2(d.x, 0.0)));
    float bl = luma(pic(uv + vec2(-d.x, d.y))); float bc = luma(pic(uv + vec2(0.0, d.y))); float br = luma(pic(uv + vec2(d.x, d.y)));
    float gx = tr + 2.0 * mr + br - tl - 2.0 * ml - bl;
    float gy = bl + 2.0 * bc + br - tl - 2.0 * tc - tr;
    return sqrt(gx * gx + gy * gy);
}
vec3 colourful(vec3 c, float s) { return mix(vec3(luma(c)), c, s); }
"""

    /** The dials, after the look. */
    const val ADJUST = """
vec3 adjust(vec3 c) {
    c = c + bri;
    c = (c - 0.5) * con + 0.5;
    c = colourful(c, sat);
    c = pow(clamp(c, 0.0, 1.0), vec3(gam));
    return clamp(c, 0.0, 1.0);
}
"""

    /**
     * Depth, before the other dials: what is darker or lighter than what is around it (two rings, 2.5 and 5 pixels of [HELPERS]' unit out) goes further
     * so, a strong edge less than a faint one and light less than dark, or a bright rim stood round everything; and a little S of contrast.
     */
    const val DEEPER = """
vec3 deeper(vec2 uv, vec3 c) {
    vec2 a = unit() * 2.5; vec2 b = unit() * 5.0;
    vec3 ring = pic(uv + vec2(a.x, 0.0)) + pic(uv - vec2(a.x, 0.0)) + pic(uv + vec2(0.0, a.y)) + pic(uv - vec2(0.0, a.y));
    ring += pic(uv + b) + pic(uv - b) + pic(uv + vec2(b.x, -b.y)) + pic(uv + vec2(-b.x, b.y));
    float d = luma(pic(uv)) - luma(ring) * 0.125;
    d = d / (1.0 + 4.0 * abs(d));
    if (d > 0.0) { d = d * 0.6; }
    c = clamp(c + d * dep * 1.7, 0.0, 1.0);
    return mix(c, c * c * (3.0 - 2.0 * c), dep * 0.25);
}
"""

    /** What comes out at `uv`: `str` of the look over the picture, then depth and the dials; the picture as it is left of `cut`. */
    const val SEEN = """
vec3 seen(vec2 uv) { if (uv.x < cut) { return pic(uv); } vec3 c = mix(pic(uv), look(uv), str); if (dep > 0.0) { c = deeper(uv, c); } return adjust(c); }
"""
    /** A number as a shader has it, never "1.0E-4". */
    fun said(v: Float): String { val n = kotlin.math.round(v * 10_000).toInt(); return (if (n < 0) "-" else "") + "${kotlin.math.abs(n) / 10_000}." + (kotlin.math.abs(n) % 10_000).toString().padStart(4, '0') }

    fun look(l: VideoLook): String = "vec3 look(vec2 uv) {\n" + when (l) {
        VideoLook.None -> "    return pic(uv);"
        // Flat colours of a drawing made full and deep, hues and whites as they are, its lines crisp and black. The middle goes a little darker and further
        // from the light; the dark goes down with it, its steps kept; what is darker than what is around it (ink) goes deeper than a dark place does, so a
        // night scene keeps what is in it. A colour already strong is brought up less, so it doesn't glow.
        VideoLook.Anime -> """
    vec2 d = px;
    vec2 w = unit() * 2.0;
    vec3 c = pic(uv);
    vec3 blur = (pic(uv + vec2(d.x, 0.0)) + pic(uv - vec2(d.x, 0.0)) + pic(uv + vec2(0.0, d.y)) + pic(uv - vec2(0.0, d.y))) * 0.25;
    float wide = luma(pic(uv + vec2(w.x, 0.0)) + pic(uv - vec2(w.x, 0.0)) + pic(uv + vec2(0.0, w.y)) + pic(uv - vec2(0.0, w.y))) * 0.25;
    c = clamp(c + (c - blur) * 0.7, 0.0, 1.0);
    float l = luma(c);
    float s = max(c.r, max(c.g, c.b)) - min(c.r, min(c.g, c.b));
    float lit = smoothstep(0.2, 0.5, l);
    float deep = mix(l * 0.72, l * 1.2 - 0.158, lit);
    deep = deep * (1.0 - 0.65 * smoothstep(0.03, 0.2, wide - l) * (1.0 - smoothstep(0.35, 0.7, l)));
    float full = mix(1.2, mix(1.44, 1.15, smoothstep(0.45, 0.95, s)), lit);
    return clamp(vec3(deep) + (c - vec3(l)) * full, 0.0, 1.0);"""
        // Black as black, for a screen whose black is dark (OLED), and strong contrast above it. The dark goes down in a curve rather than being cut off,
        // so a night scene keeps its shapes; a colour is taken for as light as its strongest part says, or a deep blue went black.
        VideoLook.DeepBlack -> """
    vec2 d = px;
    vec3 c = pic(uv);
    vec3 blur = (pic(uv + vec2(d.x, 0.0)) + pic(uv - vec2(d.x, 0.0)) + pic(uv + vec2(0.0, d.y)) + pic(uv - vec2(0.0, d.y))) * 0.25;
    c = clamp(c + (c - blur) * 0.9, 0.0, 1.0);
    float l = luma(c);
    float most = max(c.r, max(c.g, c.b));
    float s = most - min(c.r, min(c.g, c.b));
    float lit = smoothstep(0.2, 0.5, l);
    float toe = smoothstep(0.0, 0.24, max(l, most * 0.5));
    float deep = mix(l * 0.74, l * 1.29 - 0.215, lit) * toe;
    float full = mix(1.4, mix(1.6, 1.2, smoothstep(0.45, 0.95, s)), lit) * mix(0.35, 1.0, toe);
    return clamp(vec3(deep) + (c - vec3(l)) * full, 0.0, 1.0);"""
        // Sharper (the picture less its blur), the dull colours brought up more than the bright, a gentle S of contrast.
        VideoLook.Enhance -> """
    vec2 d = px;
    vec3 c = pic(uv);
    vec3 blur = (pic(uv + vec2(d.x, 0.0)) + pic(uv - vec2(d.x, 0.0)) + pic(uv + vec2(0.0, d.y)) + pic(uv - vec2(0.0, d.y))) * 0.25;
    c = clamp(c + (c - blur) * 0.6, 0.0, 1.0);
    float s = max(c.r, max(c.g, c.b)) - min(c.r, min(c.g, c.b));
    c = colourful(c, 1.0 + 0.45 * (1.0 - s));
    c = clamp(c, 0.0, 1.0);
    return mix(c, c * c * (3.0 - 2.0 * c), 0.3);"""
        VideoLook.Vivid -> """
    vec3 c = pic(uv);
    c = colourful(c, 1.65);
    return (c - 0.5) * 1.1 + 0.5;"""
        // The dark and the middle lifted, as a film made for HDR looks on a screen without it; a little colour given back.
        VideoLook.Brighter -> """
    vec3 c = clamp(pic(uv), 0.0, 1.0);
    c = pow(c, vec3(0.68));
    return colourful(c, 1.15);"""
        VideoLook.Warm -> """
    vec3 c = pic(uv);
    return c * vec3(1.08, 1.0, 0.86) + vec3(0.02, 0.01, 0.0);"""
        VideoLook.Cool -> """
    vec3 c = pic(uv);
    return c * vec3(0.88, 0.99, 1.1) + vec3(0.0, 0.0, 0.02);"""
        VideoLook.Mono -> """
    float l = luma(pic(uv));
    l = (l - 0.5) * 1.12 + 0.5;
    return vec3(l);"""
        VideoLook.Sepia -> """
    vec3 c = pic(uv);
    return vec3(dot(c, vec3(0.393, 0.769, 0.189)), dot(c, vec3(0.349, 0.686, 0.168)), dot(c, vec3(0.272, 0.534, 0.131)));"""
        // Green, the dark brought up, grain that moves, lines across and a round edge, as through goggles.
        VideoLook.NightVision -> """
    vec2 d = unit();
    float l = luma(pic(uv));
    l = pow(clamp(l, 0.0, 1.0), 0.6) * 1.35;
    l += (hash(floor(uv / d) + vec2(fract(t * 7.0) * 91.0, fract(t * 3.0) * 57.0)) - 0.5) * 0.16;
    float lines = 0.86 + 0.14 * sin(uv.y / d.y * 1.5708);
    vec2 o = uv - 0.5;
    float ring = smoothstep(0.78, 0.3, length(o * vec2(1.0, 0.75)));
    return vec3(0.12, 1.0, 0.22) * l * lines * ring;"""
        // Cold to hot: black, blue, purple, red, yellow, white.
        VideoLook.Thermal -> """
    float l = clamp(luma(pic(uv)), 0.0, 1.0);
    vec3 c = mix(vec3(0.0, 0.0, 0.12), vec3(0.15, 0.1, 0.85), smoothstep(0.0, 0.22, l));
    c = mix(c, vec3(0.7, 0.1, 0.75), smoothstep(0.22, 0.42, l));
    c = mix(c, vec3(1.0, 0.15, 0.1), smoothstep(0.42, 0.6, l));
    c = mix(c, vec3(1.0, 0.85, 0.05), smoothstep(0.6, 0.82, l));
    return mix(c, vec3(1.0), smoothstep(0.82, 1.0, l));"""
        // Few, bold colours, ink where things meet, and dots in the shade, as printed.
        VideoLook.Comic -> """
    vec2 d = unit();
    vec3 c = pow(clamp(pic(uv), 0.0, 1.0), vec3(0.8));
    c = clamp(colourful(c, 1.45), 0.0, 1.0);
    float l = luma(c);
    float bands = floor(l * 5.0 + 0.5) / 5.0;
    c = clamp(c * (bands / max(l, 0.02)), 0.0, 1.0);
    float ink = 1.0 - 0.85 * smoothstep(0.45, 0.85, edge(uv));
    vec2 cell = fract(uv / (d * 5.0)) - 0.5;
    float dots = length(cell) < (1.0 - l) * 0.5 ? 0.82 : 1.0;
    return c * ink * dots;"""
        // Pencil on paper: lines where things meet, hatching in the dark, the paper's grain.
        VideoLook.Sketch -> """
    vec2 d = unit();
    float e = edge(uv);
    float pencil = 1.0 - smoothstep(0.12, 0.6, e);
    float l = luma(pic(uv));
    vec2 p = uv / d;
    float hatch = 1.0;
    if (l < 0.45 && mod(p.x + p.y, 7.0) < 1.2) hatch = 0.72;
    if (l < 0.22 && mod(p.x - p.y, 7.0) < 1.2) hatch = hatch * 0.72;
    float grain = 0.95 + 0.05 * hash(floor(p));
    return vec3(1.0, 0.98, 0.93) * pencil * hatch * grain;"""
        // An old tape: the lines waver, the colours slip apart and bleed, grain, and a band of noise that rolls down.
        VideoLook.Vhs -> """
    vec2 d = unit();
    float row = floor(uv.y / (d.y * 2.0));
    float wave = sin(uv.y * 38.0 + t * 2.7) * d.x * 1.4 + (hash(vec2(row, floor(t * 24.0))) - 0.5) * d.x * 1.6;
    float band = fract(t * 0.11);
    float near = 1.0 - smoothstep(0.0, 0.035, abs(uv.y - band));
    vec2 q = vec2(uv.x + wave + near * (hash(vec2(row, t)) - 0.5) * d.x * 14.0, uv.y);
    float r = (pic(q + vec2(d.x * 2.5, 0.0)).r + pic(q + vec2(d.x * 4.0, 0.0)).r) * 0.5;
    float g = (pic(q).g + pic(q + vec2(d.x, 0.0)).g) * 0.5;
    float b = (pic(q - vec2(d.x * 2.5, 0.0)).b + pic(q - vec2(d.x * 4.0, 0.0)).b) * 0.5;
    vec3 c = colourful(vec3(r, g, b), 0.8);
    c = c * (0.9 + 0.1 * sin(uv.y / d.y * 1.5708));
    c += (hash(floor(uv / d) + vec2(fract(t * 5.0) * 77.0, 0.0)) - 0.5) * (0.07 + near * 0.35);
    return c * vec3(1.03, 1.0, 0.96) + vec3(0.02);"""
        // Strokes of a brush: of four patches round each place, the colour of the evenest (Kuwahara's), so that edges stay and the rest runs together; then a soft glow.
        VideoLook.Painted -> """
    vec2 d = unit() * 1.6;
    vec3 best = vec3(0.0); float least = 1000.0;
    for (int q = 0; q < 4; q++) {
        vec2 s = vec2(q == 0 || q == 2 ? 1.0 : -1.0, q < 2 ? 1.0 : -1.0);
        vec3 m = vec3(0.0); float m1 = 0.0; float m2 = 0.0;
        for (int i = 0; i < 3; i++) { for (int j = 0; j < 3; j++) {
            vec3 c = pic(uv + s * vec2(float(i), float(j)) * d);
            float l = luma(c); m += c; m1 += l; m2 += l * l;
        } }
        m1 /= 9.0;
        float v = m2 / 9.0 - m1 * m1;
        if (v < least) { least = v; best = m / 9.0; }
    }
    vec3 glow = (pic(uv + d * vec2(7.0, 0.0)) + pic(uv - d * vec2(7.0, 0.0)) + pic(uv + d * vec2(0.0, 7.0)) + pic(uv - d * vec2(0.0, 7.0)) + pic(uv + d * 5.0) + pic(uv - d * 5.0) + pic(uv + d * vec2(5.0, -5.0)) + pic(uv + d * vec2(-5.0, 5.0))) * 0.125;
    best = clamp(best, 0.0, 1.0); glow = clamp(glow, 0.0, 1.0);
    vec3 soft = 1.0 - (1.0 - best) * (1.0 - glow * 0.4);
    return colourful(mix(best, soft, 0.6), 1.2) * vec3(1.02, 1.0, 0.97);"""
    } + "\n}\n"

    /** For Skia (a computer): the picture is the child `image`, read in its own pixels. */
    fun skia(l: VideoLook): String = """
uniform shader image;
uniform vec2 px;
uniform float t;
uniform float bri;
uniform float con;
uniform float sat;
uniform float gam;
uniform float dep;
uniform float str;
uniform float cut;
vec3 pic(vec2 uv) { return image.eval(uv / px).rgb; }
$HELPERS
${look(l)}
$DEEPER
$ADJUST
$SEEN
vec4 main(vec2 at) { return vec4(seen(at * px), 1.0); }
"""

    /** For mpv's own drawing (an iPhone): a shader on what it draws last, the dials written into it, or given as it draws ([live], [LiveDials]). */
    fun mpv(e: VideoEffects, cut: Float = -1f, live: Boolean = false): String {
        val names = listOf("bri" to "x", "con" to "y", "sat" to "z", "gam" to "w").map { (n, at) -> n to "${LiveDials.LOOK}.$at" } + listOf("str" to "${LiveDials.SEEN}.x", "cut" to "${LiveDials.SEEN}.y", "dep" to LiveDials.DEPTH)
        val (bri, con, sat, gam) = e.dials.map { it.toString() }
        return """//!HOOK OUTPUT
//!BIND HOOKED
//!DESC StreamLah video effects
#define px HOOKED_pt
#define t (float(frame) / 30.0)
${if (live) "uniform highp vec4 ${LiveDials.LOOK};\nuniform highp vec4 ${LiveDials.SEEN};\nuniform highp float ${LiveDials.DEPTH};\n" + names.joinToString("\n") { (n, at) -> "#define $n $at" }
          else "const float bri = $bri;\nconst float con = $con;\nconst float sat = $sat;\nconst float gam = $gam;\nconst float dep = ${said(e.dials[4])};\nconst float str = ${said(e.strength / 100f)};\nconst float cut = ${said(cut)};"}
vec3 pic(vec2 uv) { return HOOKED_tex(uv).rgb; }
$HELPERS
${look(e.look)}
$DEEPER
$ADJUST
$SEEN
vec4 hook() { return vec4(seen(HOOKED_pos), 1.0); }
""" + if (live) names.joinToString("") { (n, _) -> "#undef $n\n" } else ""
    }

    /** For Android's (OpenGL ES 2): the picture is `image`, read at `at` from the vertex shader. */
    fun gles(l: VideoLook): String = """
precision highp float;
uniform sampler2D image;
varying vec2 at;
uniform vec2 px;
uniform float t;
uniform float bri;
uniform float con;
uniform float sat;
uniform float gam;
uniform float dep;
uniform float str;
uniform float cut;
vec3 pic(vec2 uv) { return texture2D(image, uv).rgb; }
$HELPERS
${look(l)}
$DEEPER
$ADJUST
$SEEN
void main() { gl_FragColor = vec4(seen(at), 1.0); }
"""

    const val GLES_VERTEX = """
attribute vec4 corner;
varying vec2 at;
void main() {
    gl_Position = corner;
    at = vec2(corner.x * 0.5 + 0.5, corner.y * 0.5 + 0.5);
}
"""
}

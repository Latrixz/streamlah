package com.streamlah

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable

/**
 * A look over the whole picture as it plays, as YouTube's video effects: colours brought up in an old, faded anime, a dark
 * HDR film lifted on a screen without HDR, or a look for fun (night vision, a comic, a sketch, an old tape).
 */
enum class VideoLook(val word: String, /** Moves by itself (grain, a tape's wobble): drawn anew even while the picture holds. */ val moves: Boolean = false) {
    None("None"), Enhance("Enhance"), Vivid("Vivid"), Brighter("Brighter"), Warm("Warm"), Cool("Cool"), Mono("Black and white"), Sepia("Sepia"),
    NightVision("Night vision", true), Thermal("Thermal"), Comic("Comic book"), Sketch("Sketch"), Vhs("VHS", true);
    val label get() = tr(word)
}

/** The player's look and its four dials, -50 to 50 each, 0 as the video is. Kept for every video, synced and backed up as the person's. */
@Serializable @Immutable
data class VideoEffects(val look: VideoLook = VideoLook.None, val brightness: Int = 0, val contrast: Int = 0, val saturation: Int = 0, val gamma: Int = 0) {
    /** The picture as it is: nothing to draw it through. */
    val none get() = this == VideoEffects()
    /** The dials as numbers for the shader: brightness added, contrast and saturation multiplied, gamma the power the colours are raised to. */
    val dials get() = floatArrayOf(brightness / 200f, 1f + contrast / 100f, 1f + saturation / 50f, kotlin.math.exp(-gamma / 50f * kotlin.math.ln(2f)))
    companion object { const val STEP = 5; val RANGE = -50..50 }
}

/**
 * Each look as GLSL that the three players' graphics read alike: Skia's SkSL on a computer, mpv's own shaders on an iPhone,
 * OpenGL ES on Android. A look is `vec3 look(vec2 uv)`, reading the picture through `pic(uv)` (0 to 1 across), its pixels
 * `px` apart, `t` seconds on; `adjust` then applies the dials `bri`, `con`, `sat` and `gam`. Where these come from is the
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

    fun look(l: VideoLook): String = "vec3 look(vec2 uv) {\n" + when (l) {
        VideoLook.None -> "    return pic(uv);"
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
vec3 pic(vec2 uv) { return image.eval(uv / px).rgb; }
$HELPERS
${look(l)}
$ADJUST
vec4 main(vec2 at) { return vec4(adjust(look(at * px)), 1.0); }
"""

    /** For mpv's own drawing (an iPhone): a shader on what it draws last, the dials written into it. */
    fun mpv(e: VideoEffects): String {
        val (bri, con, sat, gam) = e.dials.map { it.toString() }
        return """//!HOOK OUTPUT
//!BIND HOOKED
//!DESC StreamLah video effects
#define px HOOKED_pt
#define t (float(frame) / 30.0)
const float bri = $bri;
const float con = $con;
const float sat = $sat;
const float gam = $gam;
vec3 pic(vec2 uv) { return HOOKED_tex(uv).rgb; }
$HELPERS
${look(e.look)}
$ADJUST
vec4 hook() { return vec4(adjust(look(HOOKED_pos)), 1.0); }
"""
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
vec3 pic(vec2 uv) { return texture2D(image, uv).rgb; }
$HELPERS
${look(l)}
$ADJUST
void main() { gl_FragColor = vec4(adjust(look(at)), 1.0); }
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

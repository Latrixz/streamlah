@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
package com.streamlah

import android.content.Context
import android.opengl.GLES20
import android.opengl.GLES30
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram

/**
 * Anime upscaling on Android ([Upscale]): Anime4K's passes ([MpvHooks]) drawn one after another into textures of half floats
 * (its networks' numbers go below 0 and above 1), the last of them, mixed with the video as it came, straight into what ExoPlayer shows ([MpvHooks.glesLast]). [screen] is how large the picture is
 * shown, in pixels: a video smaller than it is drawn twice as large, one as large only made cleaner, a larger one made as large first. Needs OpenGL ES 3 and, but for one pass
 * alone ([MpvHooks.simple]), textures of half floats to draw into; where these aren't, and for an HDR video or one larger than 1080p, it goes as it is.
 */
class AndroidUpscale(private val shaders: List<String>, private val screen: () -> Pair<Int, Int>, /** How much of it is seen, and where the line of before and after is ([Compare.video]). */ private val seen: () -> Pair<Float, Float>, private val failed: () -> Unit) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram = Drawn(useHdr)

    private inner class Drawn(private val hdr: Boolean) : BaseGlShaderProgram(hdr, 1) {
        private val passes = (if (MpvHooks.sized(shaders)) shaders else listOf(MpvHooks.SHOWN_FIRST) + shaders).flatMap { MpvHooks.parse(it) }
        private val programs = HashMap<Int, GlProgram>()
        private var plan: MpvHooks.Plan? = null
        private val textures = IntArray(64); private val fbos = IntArray(64)
        private var last: GlProgram? = null
        private val whole = intArrayOf(GLES30.GL_COLOR_ATTACHMENT0)

        /** [halves]: with textures of half floats to draw into between passes. */
        private fun able(halves: Boolean): Boolean {
            val version = GLES20.glGetString(GLES20.GL_VERSION).orEmpty()
            val major = Regex("OpenGL ES (\\d+)").find(version)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            val ext = GLES20.glGetString(GLES20.GL_EXTENSIONS).orEmpty()
            return major >= 3 && (!halves || major > 3 || "GL_EXT_color_buffer_half_float" in ext || "GL_EXT_color_buffer_float" in ext ||
                Regex("OpenGL ES 3\\.(\\d)").find(version)?.groupValues?.get(1)?.toIntOrNull()?.let { it >= 2 } == true)
        }

        override fun configure(inputWidth: Int, inputHeight: Int): Size {
            drop()
            val w = inputWidth.coerceAtLeast(1); val h = inputHeight.coerceAtLeast(1)
            // Larger than 1080p, there's nothing to draw larger, and the networks over 4K's pixels would be more than a phone's chip can do in time.
            if (hdr || w * h > 1920 * 1088) return Size(w, h)
            val (sw, sh) = screen()
            // Shown as large as the screen allows, the video's shape kept.
            val scale = minOf(sw.toFloat() / w, sh.toFloat() / h).takeIf { it > 0f && it.isFinite() } ?: 1f
            val p = runCatching { MpvHooks.plan(passes, w, h, kotlin.math.round(w * scale).toInt(), kotlin.math.round(h * scale).toInt()) }.getOrNull()
            if (p == null || p.steps.isEmpty() || p.slots.size > textures.size) return Size(w, h)
            if (!runCatching { able(p.before.isNotEmpty()) }.getOrDefault(false)) { failed(); return Size(w, h) }
            try {
                for (s in p.before.map { it.out }.distinct()) {
                    val t = IntArray(1); GLES20.glGenTextures(1, t, 0); textures[s] = t[0]
                    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, t[0])
                    GLES30.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES30.GL_RGBA16F, p.slots[s].w, p.slots[s].h, 0, GLES20.GL_RGBA, GLES30.GL_HALF_FLOAT, null)
                    // How it is read, blended or not, media3 says anew each time it is ([reads]).
                    for (k in listOf(GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_TEXTURE_MAG_FILTER)) GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, k, GLES20.GL_LINEAR)
                    fbos[s] = GlUtil.createFboForTexture(t[0])
                }
                for (step in p.before) programs.getOrPut(step.pass) { program(MpvHooks.gles(passes[step.pass])) }
                last = program(MpvHooks.glesLast(passes, p))
                GlUtil.checkGlError()
            } catch (e: Exception) {
                android.util.Log.w("StreamLah", "Anime upscaling: $e"); drop(); failed(); return Size(w, h)
            }
            plan = p
            return Size(p.w, p.h)
        }

        private fun program(fragment: String) = GlProgram(MpvHooks.GLES_VERTEX, fragment).apply {
            setBufferAttribute("corner", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
        }

        /**
         * What was drawn there last is let go: a phone's chip draws in tiles, and would otherwise fetch all of the old picture from memory
         * for each pass, to draw over every pixel of it.
         */
        private fun afresh() = GLES30.glInvalidateFramebuffer(GLES20.GL_FRAMEBUFFER, 1, whole, 0)

        private fun GlProgram.reads(step: MpvHooks.Step, p: MpvHooks.Plan, input: Int, prefix: String, from: Int): Int {
            var unit = from
            for ((name, slot) in step.reads) {
                if (getUniformLocation("$prefix${name}_raw") >= 0) setSamplerTexIdUniform("$prefix${name}_raw", if (slot == 0) input else textures[slot], unit++, if (slot > 0 && p.exact(slot)) GLES20.GL_NEAREST else GLES20.GL_LINEAR)
                setFloatsUniformIfPresent("$prefix${name}_size", floatArrayOf(p.slots[slot].w.toFloat(), p.slots[slot].h.toFloat()))
            }
            return unit
        }

        override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
            val p = plan; val last = last
            if (p != null && last != null) {
                // What ExoPlayer draws into, given back once the passes have drawn into their own.
                val target = IntArray(1); GLES20.glGetIntegerv(GLES20.GL_FRAMEBUFFER_BINDING, target, 0)
                for (step in p.before) {
                    val prog = programs.getValue(step.pass)
                    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbos[step.out]); GLES20.glViewport(0, 0, step.w, step.h); afresh()
                    prog.use(); prog.reads(step, p, inputTexId, "", 0)
                    prog.bindAttributesAndUniforms()
                    GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
                }
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, target[0]); GLES20.glViewport(0, 0, p.w, p.h); afresh()
                last.use()
                last.setSamplerTexIdUniform("plain", inputTexId, 0)
                p.steps.takeLast(p.last).foldIndexed(1) { i, unit, step -> last.reads(step, p, inputTexId, "s${i}_", unit) }
                val (strength, cut) = seen(); last.setFloatUniform("strength", strength); last.setFloatUniform("cut", cut)
                last.bindAttributesAndUniforms()
            } else { plain.use(); plain.setSamplerTexIdUniform("image", inputTexId, 0); plain.bindAttributesAndUniforms() }
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GlUtil.checkGlError()
        }

        /** As it is, where the passes couldn't be made: OpenGL ES 2's, which every device has. */
        private val plain by lazy { GlProgram(EffectShader.GLES_VERTEX, "precision highp float;\nuniform sampler2D image;\nvarying vec2 at;\nvoid main() { gl_FragColor = texture2D(image, at); }\n").apply {
            setBufferAttribute("corner", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
        } }

        private fun drop() {
            plan = null
            programs.values.forEach { runCatching { it.delete() } }; programs.clear()
            last?.let { runCatching { it.delete() } }; last = null
            for (i in textures.indices) {
                if (fbos[i] != 0) runCatching { GLES20.glDeleteFramebuffers(1, intArrayOf(fbos[i]), 0) }
                if (textures[i] != 0) runCatching { GLES20.glDeleteTextures(1, intArrayOf(textures[i]), 0) }
                fbos[i] = 0; textures[i] = 0
            }
        }

        override fun release() { super.release(); drop() }
    }
}

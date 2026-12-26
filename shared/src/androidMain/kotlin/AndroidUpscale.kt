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
 * (its networks' numbers go below 0 and above 1), the last mixed with the video as it came into what ExoPlayer shows. [screen] is how large the picture is
 * shown, in pixels: a video smaller than it is drawn twice as large, one as large only made cleaner. Needs OpenGL ES 3 and
 * textures of half floats to draw into; where these aren't, and for an HDR video or one larger than 1080p, it goes as it is.
 */
class AndroidUpscale(private val shaders: List<String>, private val screen: () -> Pair<Int, Int>, /** How much of it is seen, and where the line of before and after is ([Compare.video]). */ private val seen: () -> Pair<Float, Float>, private val failed: () -> Unit) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram = Drawn(useHdr)

    private inner class Drawn(private val hdr: Boolean) : BaseGlShaderProgram(hdr, 1) {
        private val passes = shaders.flatMap { MpvHooks.parse(it) }
        private val programs = HashMap<Int, GlProgram>()
        private var plan: MpvHooks.Plan? = null
        private val textures = IntArray(64); private val fbos = IntArray(64)
        private var copy: GlProgram? = null

        private fun able(): Boolean {
            if (hdr) return false
            val version = GLES20.glGetString(GLES20.GL_VERSION).orEmpty()
            val major = Regex("OpenGL ES (\\d+)").find(version)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            val ext = GLES20.glGetString(GLES20.GL_EXTENSIONS).orEmpty()
            return major >= 3 && (major > 3 || "GL_EXT_color_buffer_half_float" in ext || "GL_EXT_color_buffer_float" in ext ||
                Regex("OpenGL ES 3\\.(\\d)").find(version)?.groupValues?.get(1)?.toIntOrNull()?.let { it >= 2 } == true)
        }

        override fun configure(inputWidth: Int, inputHeight: Int): Size {
            drop()
            val w = inputWidth.coerceAtLeast(1); val h = inputHeight.coerceAtLeast(1)
            // Larger than 1080p, there's nothing to draw larger, and the networks over 4K's pixels would be more than a phone's chip can do in time.
            if (w * h > 1920 * 1088 || !runCatching { able() }.getOrDefault(false)) { if (!hdr && w * h <= 1920 * 1088) failed(); return Size(w, h) }
            val (sw, sh) = screen()
            // Shown as large as the screen allows, the video's shape kept.
            val scale = minOf(sw.toFloat() / w, sh.toFloat() / h).takeIf { it > 0f && it.isFinite() } ?: 1f
            val p = runCatching { MpvHooks.plan(passes, w, h, kotlin.math.round(w * scale).toInt(), kotlin.math.round(h * scale).toInt()) }.getOrNull()
            if (p == null || p.slots.size > textures.size) return Size(w, h)
            try {
                for (s in 1 until p.slots.size) {
                    val t = IntArray(1); GLES20.glGenTextures(1, t, 0); textures[s] = t[0]
                    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, t[0])
                    GLES30.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES30.GL_RGBA16F, p.slots[s].w, p.slots[s].h, 0, GLES20.GL_RGBA, GLES30.GL_HALF_FLOAT, null)
                    for ((k, v) in listOf(GLES20.GL_TEXTURE_MIN_FILTER to GLES20.GL_LINEAR, GLES20.GL_TEXTURE_MAG_FILTER to GLES20.GL_LINEAR, GLES20.GL_TEXTURE_WRAP_S to GLES20.GL_CLAMP_TO_EDGE, GLES20.GL_TEXTURE_WRAP_T to GLES20.GL_CLAMP_TO_EDGE))
                        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, k, v)
                    fbos[s] = GlUtil.createFboForTexture(t[0])
                }
                for (step in p.steps) programs.getOrPut(step.pass) { program(MpvHooks.gles(passes[step.pass])) }
                copy = program(MpvHooks.GLES_COPY)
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

        override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
            val p = plan
            val copy = copy
            // What ExoPlayer draws into, given back once the passes have drawn into their own.
            val target = IntArray(1); GLES20.glGetIntegerv(GLES20.GL_FRAMEBUFFER_BINDING, target, 0)
            fun tex(slot: Int) = if (slot == 0) inputTexId else textures[slot]
            if (p != null && copy != null) for (step in p.steps) {
                val prog = programs.getValue(step.pass)
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbos[step.out]); GLES20.glViewport(0, 0, step.w, step.h)
                prog.use()
                var unit = 0
                for ((name, slot) in step.reads) {
                    if (prog.getUniformLocation("${name}_raw") >= 0) prog.setSamplerTexIdUniform("${name}_raw", tex(slot), unit++)
                    prog.setFloatsUniformIfPresent("${name}_size", floatArrayOf(p.slots[slot].w.toFloat(), p.slots[slot].h.toFloat()))
                }
                prog.bindAttributesAndUniforms()
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            }
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, target[0])
            val (w, h) = if (p != null) p.w to p.h else 0 to 0
            if (w > 0) GLES20.glViewport(0, 0, w, h)
            val c = copy ?: plain
            c.use()
            c.setSamplerTexIdUniform("image", if (p != null) tex(p.result) else inputTexId, 0)
            if (c === copy) { c.setSamplerTexIdUniform("plain", inputTexId, 1); val (strength, cut) = seen(); c.setFloatUniform("strength", strength); c.setFloatUniform("cut", cut) }
            c.bindAttributesAndUniforms()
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
            copy?.let { runCatching { it.delete() } }; copy = null
            for (i in textures.indices) {
                if (fbos[i] != 0) runCatching { GLES20.glDeleteFramebuffers(1, intArrayOf(fbos[i]), 0) }
                if (textures[i] != 0) runCatching { GLES20.glDeleteTextures(1, intArrayOf(textures[i]), 0) }
                fbos[i] = 0; textures[i] = 0
            }
        }

        override fun release() { super.release(); drop() }
    }
}

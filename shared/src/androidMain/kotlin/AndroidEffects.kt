@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
package com.streamlah

import android.content.Context
import android.opengl.GLES20
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram

/**
 * The player's video effects on Android: ExoPlayer draws each frame through [look] on the graphics chip ([EffectShader.gles]).
 * The dials are read from [dials] at every frame, so turning one changes the picture without the frames' way being built again;
 * only another look is a new effect. An HDR video goes on as it is: its colours aren't the 0 to 1 the looks are made for.
 */
class VideoEffect(private val look: VideoLook, /** How much of the look, and where the line of before and after is ([Compare.video]). */ private val seen: () -> Pair<Float, Float>, private val dials: () -> FloatArray) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram = Drawn(look, seen, dials, useHdr)

    private class Drawn(look: VideoLook, private val seen: () -> Pair<Float, Float>, private val dials: () -> FloatArray, private val hdr: Boolean) : BaseGlShaderProgram(hdr, 1) {
        private val program = GlProgram(EffectShader.GLES_VERTEX, if (hdr) AS_IT_IS else EffectShader.gles(look)).apply {
            setBufferAttribute("corner", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
        }
        private var w = 1; private var h = 1
        override fun configure(inputWidth: Int, inputHeight: Int): Size { w = inputWidth.coerceAtLeast(1); h = inputHeight.coerceAtLeast(1); return Size(inputWidth, inputHeight) }
        override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
            program.use()
            program.setSamplerTexIdUniform("image", inputTexId, 0)
            // A look reads only what it needs: the others aren't in its program at all.
            fun put(name: String, vararg v: Float) = program.setFloatsUniformIfPresent(name, v)
            put("px", 1f / w, 1f / h); put("t", (presentationTimeUs / 1000 % 3_600_000) / 1000f)
            val d = dials(); put("bri", d[0]); put("con", d[1]); put("sat", d[2]); put("gam", d[3]); put("dep", d[4])
            val (str, cut) = seen(); put("str", str); put("cut", cut)
            program.bindAttributesAndUniforms()
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GlUtil.checkGlError()
        }
        companion object { const val AS_IT_IS = "precision highp float;\nuniform sampler2D image;\nvarying vec2 at;\nvoid main() { gl_FragColor = texture2D(image, at); }\n" }
        override fun release() { super.release(); runCatching { program.delete() } }
    }
}

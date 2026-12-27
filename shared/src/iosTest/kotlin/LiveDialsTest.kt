@file:OptIn(ExperimentalForeignApi::class)
package com.streamlah

import com.streamlah.mpv.*
import kotlinx.cinterop.*
import okio.FileSystem
import okio.Path.Companion.toPath
import okio.SYSTEM
import platform.gles3.*
import kotlin.test.*

/**
 * The dials of a look given to mpv's shader as it draws ([LiveDials], [glCalls]): the picture changes with them, the shader staying the same one,
 * and upscaling's mix the same way. DIALS: a grey video (`ffmpeg -f lavfi -i color=c=0x484848:s=320x240:d=9 -pix_fmt yuv420p grey.mp4`).
 */
class LiveDialsTest {
    private val file = platform.Foundation.NSProcessInfo.processInfo.environment["DIALS"]?.toString()

    @Test fun drawnAsTheyAreNow() = memScoped {
        val f = file ?: return@memScoped
        val gl = platform.EAGL.EAGLContext(platform.EAGL.kEAGLRenderingAPIOpenGLES3)
        assertTrue(platform.EAGL.EAGLContext.setCurrentContext(gl))
        val h = mpv_create()!!
        mapOf("vo" to "libmpv", "ao" to "null", "hwdec" to "no", "loop-file" to "inf", /* mpv's own choice draws black in the simulator, shaders of any kind */ "fbo-format" to "rgba8", "terminal" to "yes", "msg-level" to "all=warn").forEach { (k, v) -> mpv_set_option_string(h, k, v) }
        assertEquals(0, mpv_initialize(h))
        val out = alloc<CPointerVar<cnames.structs.mpv_render_context>>()
        val p = allocArray<mpv_render_param>(3)
        val init = alloc<mpv_opengl_init_params>(); init.get_proc_address = glCalls
        p[0].type = MPV_RENDER_PARAM_API_TYPE; p[0].data = MPV_RENDER_API_TYPE_OPENGL.cstr.getPointer(this)
        p[1].type = MPV_RENDER_PARAM_OPENGL_INIT_PARAMS; p[1].data = init.ptr; p[2].type = MPV_RENDER_PARAM_INVALID
        assertEquals(0, mpv_render_context_create(out.ptr, h, p))
        val render = out.value
        fun give(vararg glsl: String) = mpv_set_property_string(h, "glsl-shaders", glsl.joinToString(":") { g -> val at = "/tmp/live-dials-${g.hashCode().toUInt()}.glsl"; FileSystem.SYSTEM.write(at.toPath()) { writeUtf8(g) }; at })
        val black = "//!HOOK MAIN\n//!BIND HOOKED\n//!DESC black\nvec4 hook() { return vec4(0.0, 0.0, 0.0, 1.0); }\n"
        val cmd = allocArray<CPointerVar<ByteVar>>(3); cmd[0] = "loadfile".cstr.getPointer(this); cmd[1] = f.cstr.getPointer(this); cmd[2] = null
        assertEquals(0, mpv_command(h, cmd.reinterpret()))
        val w = 64; val fbo = alloc<UIntVar>(); val tex = alloc<UIntVar>()
        glGenTextures(1, tex.ptr); glBindTexture(GL_TEXTURE_2D.toUInt(), tex.value); glTexStorage2D(GL_TEXTURE_2D.toUInt(), 1, GL_RGBA8.toUInt(), w, w)
        glGenFramebuffers(1, fbo.ptr); glBindFramebuffer(GL_FRAMEBUFFER.toUInt(), fbo.value); glFramebufferTexture2D(GL_FRAMEBUFFER.toUInt(), GL_COLOR_ATTACHMENT0.toUInt(), GL_TEXTURE_2D.toUInt(), tex.value, 0)
        /** How light the middle of the picture is, a quarter from the left and from the right. */
        fun drawn(): Pair<Int, Int> {
            val t = alloc<mpv_opengl_fbo>(); t.fbo = fbo.value.toInt(); t.w = w; t.h = w; t.internal_format = 0
            val r = allocArray<mpv_render_param>(2); r[0].type = MPV_RENDER_PARAM_OPENGL_FBO; r[0].data = t.ptr; r[1].type = MPV_RENDER_PARAM_INVALID
            assertTrue(mpv_render_context_render(render, r) >= 0); glFinish(); glBindFramebuffer(GL_FRAMEBUFFER.toUInt(), fbo.value)
            fun at(x: Int): Int { val b = allocArray<UByteVar>(4); glReadPixels(x, w / 2, 1, 1, GL_RGBA.toUInt(), GL_UNSIGNED_BYTE.toUInt(), b); return b[1].toInt() }
            return at(w / 4) to at(w * 3 / 4)
        }
        val seen = mutableListOf<Pair<Int, Int>>()
        val end = platform.posix.time(null) + 15; var frames = 0
        while (frames < 1 && platform.posix.time(null) < end) { mpv_wait_event(h, 0.05); if (mpv_render_context_update(render) and 1uL != 0uL) { if (drawn().first > 60) frames++ } }
        assertTrue(frames > 0, "No picture")
        val e = VideoEffects(brightness = 20)
        /**
         * As the player draws, each time mpv says there is a picture: how many of them until the right side is [want] of the left, the video as it
         * is, for three seconds. Beside each other, as the simulator now and then has another grey, or none, under a shader it was just given.
         */
        fun within(near: Int, want: (Int) -> Float): Int {
            var n = 0; var now = 0 to 0; val late = platform.Foundation.NSProcessInfo.processInfo.systemUptime + 3
            while (platform.Foundation.NSProcessInfo.processInfo.systemUptime < late) {
                mpv_wait_event(h, 0.01); if (mpv_render_context_update(render) and 1uL == 0uL) continue
                now = drawn(); n++; if (kotlin.math.abs(want(now.first).coerceIn(0f, 255f) - now.second) <= near) { seen += now; return n }
            }
            println("LiveDialsTest: $n pictures, the last $now"); return 999
        }
        fun until(want: (Int) -> Float) = within(4, want)
        fun lit(b: Int): (Int) -> Float = { it + b / 200f * 255 }
        fun dial(e: VideoEffects, up: Float = 1f, upCut: Float = -1f) { dialled = LiveDials.of(e, .5f, up, upCut) }
        val look = listOf(EffectShader.mpv(VideoEffects(brightness = 20), live = true))
        dial(VideoEffects(brightness = 20)); give(*look.toTypedArray()); val said = mutableListOf(until(lit(20)))
        // Playing: the next picture has them, with no word to mpv.
        for (b in listOf(50, -20, 10, -50, 30)) { dial(VideoEffects(brightness = b)); said += until(lit(b)) }
        // Held still: mpv is told the same shader by another name ([nudged]), and draws it anew.
        mpv_set_property_string(h, "pause", "yes"); platform.posix.usleep(200_000u); mpv_render_context_update(render); drawn()
        var other = false
        val held = listOf(20, 50, -20, 30, -40).map { b -> dial(VideoEffects(brightness = b)); other = !other; give(*nudged(look, other).toTypedArray()); until(lit(b)) }
        // Depth, of a flat dark grey only its S of contrast.
        fun deep(d: Float): (Int) -> Float = { val c = it / 255f; (c + (c * c * (3 - 2 * c) - c) * d * .25f) * 255 }
        mpv_set_property_string(h, "pause", "no"); dial(VideoEffects()); val depth = listOf(within(1, deep(0f))) + listOf(100, 0, 100).map { d -> dial(VideoEffects(depth = d)); within(1, deep(d / 100f)) }
        // Upscaling's own mix, here of a shader that draws black: half of it, then a quarter.
        mpv_set_property_string(h, "pause", "no")
        dial(VideoEffects(), .5f, .5f); give(*Anime4K.mixed(listOf(black), .5f, .5f, true).toTypedArray()); val mix = mutableListOf(until { it * .5f }); dial(VideoEffects(), .25f, .5f); mix += until { it * .75f }
        println("LiveDialsTest: playing $said, held $held, depth $depth, mixed $mix; $seen")
        assertTrue(said.drop(1).all { it <= 2 } && said[0] < 99, "Playing: $said"); assertTrue(held.all { it <= 2 }, "Held: $held"); assertTrue(depth.drop(1).all { it <= 2 }, "Depth: $depth"); assertTrue(mix[0] < 99 && mix[1] <= 2, "Mixed: $mix")
        mpv_render_context_free(render); mpv_terminate_destroy(h); platform.EAGL.EAGLContext.setCurrentContext(null)
    }
}

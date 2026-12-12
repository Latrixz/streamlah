@file:OptIn(ExperimentalForeignApi::class)
package com.streamlah

import com.streamlah.mpv.*
import kotlinx.cinterop.*
import okio.Path.Companion.toPath
import kotlin.test.*

private val glesHere = platform.posix.dlopen("/System/Library/Frameworks/OpenGLES.framework/OpenGLES", platform.posix.RTLD_LAZY)

/**
 * A 10-bit video (HEVC Main 10, as most anime torrents are) decoded by VideoToolbox and drawn by OpenGL ES, as the iPhone's player does:
 * its pictures (P010) have no OpenGL ES texture to be mapped to, and mpv showed its solid blue of a picture it couldn't draw, the sound playing on.
 * Now asked in 8 bits (NV12), as an 8-bit video's are. (The simulator maps neither to a texture, so only the format is looked at here.)
 * TENBIT: such a file (`ffmpeg -f lavfi -i color=c=0xC08040:s=320x240:d=3 -c:v libx265 -pix_fmt yuv420p10le -tag:v hvc1 ten.mp4`).
 */
class TenBitTest {
    private val file = platform.Foundation.NSProcessInfo.processInfo.environment["TENBIT"]?.toString()

    @Test fun eightBits() = memScoped {
        val f = file ?: return@memScoped
        val gl = platform.EAGL.EAGLContext(platform.EAGL.kEAGLRenderingAPIOpenGLES3)
        assertTrue(platform.EAGL.EAGLContext.setCurrentContext(gl))
        val h = mpv_create()!!
        val opts = IosHost("/tmp".toPath()).options + mapOf("vo" to "libmpv", "ao" to "null", "hwdec" to "videotoolbox", "terminal" to "yes", "msg-level" to "all=warn,vd=v,vo=v")
        opts.forEach { (k, v) -> mpv_set_option_string(h, k, v) }
        assertEquals(0, mpv_initialize(h))
        val out = alloc<CPointerVar<cnames.structs.mpv_render_context>>()
        val p = allocArray<mpv_render_param>(3)
        val init = alloc<mpv_opengl_init_params>(); init.get_proc_address = staticCFunction { _, name -> platform.posix.dlsym(glesHere, name?.toKString() ?: "") }
        p[0].type = MPV_RENDER_PARAM_API_TYPE; p[0].data = MPV_RENDER_API_TYPE_OPENGL.cstr.getPointer(this)
        p[1].type = MPV_RENDER_PARAM_OPENGL_INIT_PARAMS; p[1].data = init.ptr; p[2].type = MPV_RENDER_PARAM_INVALID
        assertEquals(0, mpv_render_context_create(out.ptr, h, p))
        val render = out.value
        val cmd = allocArray<CPointerVar<ByteVar>>(3); cmd[0] = "loadfile".cstr.getPointer(this); cmd[1] = f.cstr.getPointer(this); cmd[2] = null
        assertEquals(0, mpv_command(h, cmd.reinterpret()))
        fun get(name: String) = mpv_get_property_string(h, name)?.let { s -> s.toKString().also { mpv_free(s) } }
        var format: String? = null
        val end = platform.posix.time(null) + 15
        while (format == null && platform.posix.time(null) < end) { mpv_wait_event(h, 0.05); if (mpv_render_context_update(render) and 1uL != 0uL) format = get("video-params/hw-pixelformat") }
        println("TenBitTest: hwdec-current=${get("hwdec-current")}, VideoToolbox hands over $format")
        mpv_render_context_free(render); mpv_terminate_destroy(h)
        platform.EAGL.EAGLContext.setCurrentContext(null)
        assertEquals("nv12", format)
    }
}

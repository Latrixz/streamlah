package com.streamlah

import com.sun.jna.*
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference

/**
 * An OpenGL context of the player's own, off the screen: where Anime4K is drawn ([Upscale]), mpv draws each picture on the graphics
 * chip into a texture of this context's, and its pixels are read back into the Skia picture the player shows as ever. Made, made current
 * and let go on the one thread that draws. A Mac's is CGL's; Windows' WGL's, on a hidden window of its own; Linux's EGL's.
 * Drawn by the processor (Mesa's llvmpipe, a computer or VM with no graphics driver), it is no use: Anime4K would crawl.
 */
internal abstract class OffscreenGl {
    /** Made current on this thread; false where it couldn't be. */
    abstract fun current(): Boolean
    /** Where OpenGL's function [name] is; null where it has none. */
    abstract fun proc(name: String): Pointer?
    abstract fun close()

    companion object {
        private val os = System.getProperty("os.name")
        /** Whether one is made here: a Mac's, Windows' (tried on Windows 11 in Parallels: 24 pictures a second, through Anime4K) and Linux's. */
        val can = os.startsWith("Mac") || os.startsWith("Win") || os.startsWith("Linux")
        fun make(): OffscreenGl? = runCatching { if (os.startsWith("Mac")) CglContext.make() else if (os.startsWith("Win")) WglContext.make() else if (os.startsWith("Linux")) EglContext.make() else null }
            .onFailure { System.err.println("OpenGL: $it") }.getOrNull()
        /** OpenGL drawn by the processor: Mesa's llvmpipe and softpipe, Windows' own, SwiftShader. */
        fun software(renderer: String?) = renderer == null || listOf("llvmpipe", "softpipe", "software", "gdi generic", "swiftshader").any { it in renderer.lowercase() }
    }
}

/** The Mac's: a context of OpenGL 3.2 core (4.1 where the chip has it), on the graphics chip, with no window. */
private class CglContext(private val ctx: Pointer) : OffscreenGl() {
    interface Cgl : Library {
        fun CGLChoosePixelFormat(attribs: IntArray, pix: PointerByReference, npix: IntByReference): Int
        fun CGLCreateContext(pix: Pointer, share: Pointer?, ctx: PointerByReference): Int
        fun CGLDestroyPixelFormat(pix: Pointer): Int
        fun CGLSetCurrentContext(ctx: Pointer?): Int
        fun CGLDestroyContext(ctx: Pointer): Int
    }
    companion object {
        private val lib by lazy { Native.load("OpenGL", Cgl::class.java) }
        private val gl by lazy { NativeLibrary.getInstance("OpenGL") }
        fun make(): OffscreenGl? {
            // Core profile 3.2, accelerated, on any of the Mac's chips (offline ones too).
            val attribs = intArrayOf(99, 0x3200, 73, 96, 0)
            val pix = PointerByReference(); val n = IntByReference()
            if (lib.CGLChoosePixelFormat(attribs, pix, n) != 0 || pix.value == null) return null
            val out = PointerByReference()
            val ok = lib.CGLCreateContext(pix.value, null, out) == 0
            lib.CGLDestroyPixelFormat(pix.value)
            return if (ok && out.value != null) CglContext(out.value) else null
        }
    }
    override fun current() = lib.CGLSetCurrentContext(ctx) == 0
    override fun proc(name: String): Pointer? = runCatching { gl.getFunction(name) as Pointer }.getOrNull()
    override fun close() { lib.CGLSetCurrentContext(null); lib.CGLDestroyContext(ctx) }
}

/**
 * Windows': WGL's context on a window no one sees, made by a thread of its own that answers what Windows asks of its windows (one that
 * never answered could keep a program sending to every window waiting). Every player's context is on that one window.
 */
private class WglContext(private val ctx: Pointer) : OffscreenGl() {
    interface User32 : Library {
        fun RegisterClassExW(c: Pointer): Short
        fun CreateWindowExW(exStyle: Int, cls: WString, name: WString, style: Int, x: Int, y: Int, w: Int, h: Int, parent: Pointer?, menu: Pointer?, inst: Pointer?, param: Pointer?): Pointer?
        fun GetDC(hwnd: Pointer): Pointer?
        fun GetMessageW(msg: Pointer, hwnd: Pointer?, min: Int, max: Int): Int
        fun TranslateMessage(msg: Pointer): Int
        fun DispatchMessageW(msg: Pointer): Pointer?
    }
    interface Gdi32 : Library {
        fun ChoosePixelFormat(hdc: Pointer, pfd: Pointer): Int
        fun SetPixelFormat(hdc: Pointer, format: Int, pfd: Pointer): Int
    }
    interface Wgl : Library {
        fun wglCreateContext(hdc: Pointer): Pointer?
        fun wglMakeCurrent(hdc: Pointer?, ctx: Pointer?): Int
        fun wglDeleteContext(ctx: Pointer): Int
        fun wglGetProcAddress(name: String): Pointer?
    }
    interface Kernel32 : Library { fun GetModuleHandleW(name: WString?): Pointer? }
    companion object {
        private val user by lazy { Native.load("user32", User32::class.java) }
        private val gdi by lazy { Native.load("gdi32", Gdi32::class.java) }
        private val wgl by lazy { Native.load("opengl32", Wgl::class.java) }
        private val gl32 by lazy { NativeLibrary.getInstance("opengl32") }
        /** The hidden window's device context, its pixel format set; null where it couldn't be made. */
        private val dc: Pointer? by lazy {
            val made = java.util.concurrent.CompletableFuture<Pointer?>()
            Thread({
                runCatching {
                    val inst = Native.load("kernel32", Kernel32::class.java).GetModuleHandleW(null)
                    val name = WString("StreamLahGL")
                    // WNDCLASSEXW: CS_OWNDC, so the window keeps one device context, and Windows' own answers to every message.
                    val cls = Memory(80).apply { clear(); setInt(0, 80); setInt(4, 0x20); setPointer(8, NativeLibrary.getInstance("user32").getFunction("DefWindowProcW")); setPointer(24, inst); setPointer(64, Memory(name.length * 2L + 2).apply { clear(); setWideString(0, name.toString()) }.also { keep = it }) }
                    user.RegisterClassExW(cls)
                    // A popup never shown: WS_POPUP | WS_CLIPSIBLINGS | WS_CLIPCHILDREN.
                    val hwnd = user.CreateWindowExW(0, name, WString("StreamLah"), 0x80000000.toInt() or 0x04000000 or 0x02000000, 0, 0, 16, 16, null, null, inst, null) ?: error("no window")
                    val hdc = user.GetDC(hwnd) ?: error("no device context")
                    // PIXELFORMATDESCRIPTOR: OpenGL on a window, 32 bits of colour.
                    val pfd = Memory(40).apply { clear(); setShort(0, 40); setShort(2, 1); setInt(4, 0x04 or 0x20 or 0x01); setByte(8, 0); setByte(9, 32); setByte(23, 24); setByte(24, 8) }
                    val format = gdi.ChoosePixelFormat(hdc, pfd)
                    if (format == 0 || gdi.SetPixelFormat(hdc, format, pfd) == 0) error("no pixel format")
                    made.complete(hdc)
                }.onFailure { System.err.println("OpenGL window: $it"); made.complete(null); return@Thread }
                val msg = Memory(48)
                while (user.GetMessageW(msg, null, 0, 0) > 0) { user.TranslateMessage(msg); user.DispatchMessageW(msg) }
            }, "gl-window").apply { isDaemon = true; start() }
            made.get()
        }
        // The class's name, held for as long as the class is.
        private var keep: Memory? = null
        fun make(): OffscreenGl? {
            val hdc = dc ?: return null
            val ctx = wgl.wglCreateContext(hdc) ?: return null
            return WglContext(ctx)
        }
    }
    override fun current() = dc?.let { wgl.wglMakeCurrent(it, ctx) != 0 } ?: false
    // Functions newer than OpenGL 1.1 come from the driver (wglGetProcAddress); 1.1's only from opengl32 itself.
    override fun proc(name: String): Pointer? = wgl.wglGetProcAddress(name)?.takeIf { Pointer.nativeValue(it) !in -1L..3L }
        ?: runCatching { gl32.getFunction(name) as Pointer }.getOrNull()
    override fun close() { wgl.wglMakeCurrent(null, null); wgl.wglDeleteContext(ctx) }
}

/**
 * Linux's: EGL's, on the desktop's display (X or Wayland, as Mesa or the driver finds it) or, with none, on no display at all
 * (EGL_MESA_platform_surfaceless); a pbuffer of one pixel to be current on, as the pictures go into a texture of its own.
 */
private class EglContext(private val display: Pointer, private val surface: Pointer, private val ctx: Pointer) : OffscreenGl() {
    interface Egl : Library {
        fun eglGetDisplay(native: Pointer?): Pointer?
        fun eglGetPlatformDisplay(platform: Int, native: Pointer?, attribs: Pointer?): Pointer?
        fun eglInitialize(d: Pointer, major: IntByReference?, minor: IntByReference?): Int
        fun eglBindAPI(api: Int): Int
        fun eglChooseConfig(d: Pointer, attribs: IntArray, configs: Array<Pointer?>, size: Int, n: IntByReference): Int
        fun eglCreatePbufferSurface(d: Pointer, config: Pointer, attribs: IntArray): Pointer?
        fun eglCreateContext(d: Pointer, config: Pointer, share: Pointer?, attribs: IntArray): Pointer?
        fun eglMakeCurrent(d: Pointer, draw: Pointer?, read: Pointer?, ctx: Pointer?): Int
        fun eglDestroyContext(d: Pointer, ctx: Pointer): Int
        fun eglDestroySurface(d: Pointer, s: Pointer): Int
        fun eglGetProcAddress(name: String): Pointer?
    }
    companion object {
        private val lib by lazy { Native.load("EGL", Egl::class.java) }
        private val gl by lazy { listOf("OpenGL", "GL").firstNotNullOfOrNull { runCatching { NativeLibrary.getInstance(it) }.getOrNull() } }
        private fun display(): Pointer? {
            val ways = listOf({ lib.eglGetDisplay(null) }, { lib.eglGetPlatformDisplay(0x31DD /* SURFACELESS_MESA */, null, null) })
            for (w in ways) { val d = runCatching(w).getOrNull() ?: continue; if (lib.eglInitialize(d, null, null) != 0) return d }
            return null
        }
        fun make(): OffscreenGl? {
            val d = display() ?: return null
            if (lib.eglBindAPI(0x30A2 /* OPENGL_API */) == 0) return null
            // A pbuffer, desktop OpenGL, 8 bits a colour.
            val want = intArrayOf(0x3033, 0x0001, 0x3040, 0x0008, 0x3024, 8, 0x3023, 8, 0x3022, 8, 0x3038)
            val configs = arrayOfNulls<Pointer>(1); val n = IntByReference()
            if (lib.eglChooseConfig(d, want, configs, 1, n) == 0 || n.value < 1) return null
            val config = configs[0] ?: return null
            val surface = lib.eglCreatePbufferSurface(d, config, intArrayOf(0x3057, 1, 0x3056, 1, 0x3038)) ?: return null
            // OpenGL 3.2 core as on a Mac, else whatever the driver gives.
            val ctx = lib.eglCreateContext(d, config, null, intArrayOf(0x3098, 3, 0x30FB, 2, 0x30FD, 1, 0x3038))
                ?: lib.eglCreateContext(d, config, null, intArrayOf(0x3038))
                ?: run { lib.eglDestroySurface(d, surface); return null }
            return EglContext(d, surface, ctx)
        }
    }
    override fun current() = lib.eglMakeCurrent(display, surface, surface, ctx) != 0
    override fun proc(name: String): Pointer? = lib.eglGetProcAddress(name) ?: gl?.let { runCatching { it.getFunction(name) as Pointer }.getOrNull() }
    override fun close() { lib.eglMakeCurrent(display, null, null, null); lib.eglDestroyContext(display, ctx); lib.eglDestroySurface(display, surface) }
}

/** The few OpenGL functions the player calls itself: a texture to draw into, and its pixels read back. */
internal class GlCalls(private val gl: OffscreenGl) {
    private val found = HashMap<String, com.sun.jna.Function>()
    private fun f(name: String) = found.getOrPut(name) { com.sun.jna.Function.getFunction(gl.proc(name) ?: error("OpenGL has no $name")) }
    private val one = Memory(4)
    /** Who draws: GL_RENDERER. */
    fun renderer(): String? = runCatching { (f("glGetString").invoke(Pointer::class.java, arrayOf(0x1F01)) as Pointer?)?.getString(0) }.getOrNull()
    /** A framebuffer drawing into a texture [w]×[h] of 8 bits a colour: (framebuffer, texture). */
    fun target(w: Int, h: Int): Pair<Int, Int> {
        f("glGenTextures").invoke(Void.TYPE, arrayOf(1, one)); val tex = one.getInt(0)
        f("glBindTexture").invoke(Void.TYPE, arrayOf(GL_TEXTURE_2D, tex))
        f("glTexImage2D").invoke(Void.TYPE, arrayOf(GL_TEXTURE_2D, 0, 0x8058 /* RGBA8 */, w, h, 0, 0x1908 /* RGBA */, 0x1401 /* UNSIGNED_BYTE */, null))
        f("glTexParameteri").invoke(Void.TYPE, arrayOf(GL_TEXTURE_2D, 0x2801, 0x2601)); f("glTexParameteri").invoke(Void.TYPE, arrayOf(GL_TEXTURE_2D, 0x2800, 0x2601))
        f("glBindTexture").invoke(Void.TYPE, arrayOf(GL_TEXTURE_2D, 0))
        f("glGenFramebuffers").invoke(Void.TYPE, arrayOf(1, one)); val fbo = one.getInt(0)
        f("glBindFramebuffer").invoke(Void.TYPE, arrayOf(GL_FRAMEBUFFER, fbo))
        f("glFramebufferTexture2D").invoke(Void.TYPE, arrayOf(GL_FRAMEBUFFER, 0x8CE0 /* COLOR_ATTACHMENT0 */, GL_TEXTURE_2D, tex, 0))
        val status = f("glCheckFramebufferStatus").invokeInt(arrayOf(GL_FRAMEBUFFER))
        f("glBindFramebuffer").invoke(Void.TYPE, arrayOf(GL_FRAMEBUFFER, 0))
        if (status != 0x8CD5 /* COMPLETE */) { drop(fbo, tex); error("framebuffer $status") }
        return fbo to tex
    }
    fun drop(fbo: Int, tex: Int) {
        if (fbo != 0) { one.setInt(0, fbo); f("glDeleteFramebuffers").invoke(Void.TYPE, arrayOf(1, one)) }
        if (tex != 0) { one.setInt(0, tex); f("glDeleteTextures").invoke(Void.TYPE, arrayOf(1, one)) }
    }
    /** What [fbo] holds, [w]×[h], into [to] as BGRA, [line] bytes a row. */
    fun read(fbo: Int, w: Int, h: Int, line: Int, to: Pointer) {
        f("glBindFramebuffer").invoke(Void.TYPE, arrayOf(GL_FRAMEBUFFER, fbo))
        f("glPixelStorei").invoke(Void.TYPE, arrayOf(0x0D05 /* PACK_ALIGNMENT */, 4))
        f("glPixelStorei").invoke(Void.TYPE, arrayOf(0x0D02 /* PACK_ROW_LENGTH */, line / 4))
        f("glReadPixels").invoke(Void.TYPE, arrayOf(0, 0, w, h, 0x80E1 /* BGRA */, 0x1401, to))
        f("glPixelStorei").invoke(Void.TYPE, arrayOf(0x0D02, 0))
        f("glBindFramebuffer").invoke(Void.TYPE, arrayOf(GL_FRAMEBUFFER, 0))
    }
    private companion object { const val GL_TEXTURE_2D = 0x0DE1; const val GL_FRAMEBUFFER = 0x8D40 }
}

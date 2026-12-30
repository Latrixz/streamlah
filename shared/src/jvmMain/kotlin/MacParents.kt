package com.streamlah

import com.sun.jna.Callback
import com.sun.jna.Function
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer

/**
 * A Mac asks an app for the window an element of it is in (window managers, VoiceOver, the system itself) by going from
 * each element to its parent. While Compose hands on the focus, for a tenth of a second its page answers as the element
 * that has it (AccessibleFocusHelper); Java asked just then keeps that answer for good, and an element can become its own
 * parent. The next question about the window never ends, on the thread that also brings the app forward: it can't be come
 * back to, and one processor is busy for ever. Here an element that would find itself among its parents says it is right
 * in the window instead.
 */
object MacParents {
    private interface Parent : Callback { fun invoke(self: Pointer, sel: Pointer): Pointer? }
    /** Kept, or the callback is collected while the system still calls it. */
    private var kept: Parent? = null

    /** Once, before a window opens; does nothing where Java's class isn't as it is known. */
    @Synchronized fun guard(): Boolean {
        if (kept != null) return true
        if (!System.getProperty("os.name").startsWith("Mac")) return false
        return runCatching {
            java.awt.Toolkit.getDefaultToolkit() // Java's window library, which has the class.
            val objc = NativeLibrary.getInstance("objc")
            fun sel(n: String) = objc.getFunction("sel_registerName").invokePointer(arrayOf(n))
            val cls = objc.getFunction("objc_getClass").invokePointer(arrayOf("CommonComponentAccessibility")) ?: return false
            fun at(n: String): Long? = objc.getFunction("class_getInstanceVariable").invokePointer(arrayOf(cls, n))?.let { objc.getFunction("ivar_getOffset").invokeLong(arrayOf(it)) }
            val parent = at("fParent") ?: return false; val view = at("fView") ?: return false
            val method = objc.getFunction("class_getInstanceMethod").invokePointer(arrayOf(cls, sel("parent"))) ?: return false
            val before = Function.getFunction(objc.getFunction("method_getImplementation").invokePointer(arrayOf(method)))
            val send = objc.getFunction("objc_msgSend"); val isKind = sel("isKindOfClass:")
            fun element(p: Pointer) = send.invokeInt(arrayOf(p, isKind, cls)) and 0xff != 0
            val now = object : Parent {
                override fun invoke(self: Pointer, sel: Pointer): Pointer? {
                    val up = before.invokePointer(arrayOf(self, sel))
                    var p = up; var n = 0
                    // Only what is already kept is looked at: nothing more is asked of Java.
                    while (p != null && n++ < 1000) {
                        if (p == self) return self.getPointer(view)
                        p = if (element(p)) p.getPointer(parent) else null
                    }
                    return up
                }
            }
            objc.getFunction("method_setImplementation").invokePointer(arrayOf(method, now))
            kept = now
            true
        }.onFailure { System.err.println("parents: $it") }.getOrDefault(false)
    }
}

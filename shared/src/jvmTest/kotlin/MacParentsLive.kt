package com.streamlah

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.*
import javax.accessibility.Accessible
import kotlin.test.*

/**
 * Real windows whose elements' parents are asked for while Compose hands on the focus: AX=<a library whose spoil(int) makes such a loop and walk(int*, char*) goes
 * up from every element of the app on the system's thread and counts those without an end>, GUARD=1 with [MacParents].
 */
class MacParentsLive {
    /** The first object of a class so called that [from] leads to. */
    private fun within(from: Any, name: String): Any? {
        val seen = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<Any, Boolean>()); val next = ArrayDeque(listOf(from))
        while (next.isNotEmpty()) {
            val o = next.removeFirst(); if (!seen.add(o)) continue
            if (o.javaClass.simpleName == name) return o
            if (seen.size > 200_000) return null
            if (o is Array<*>) { o.forEach { if (it != null) next.add(it) }; continue }
            var c: Class<*>? = o.javaClass
            while (c != null) { for (f in c.declaredFields) if (!f.type.isPrimitive && !java.lang.reflect.Modifier.isStatic(f.modifiers)) runCatching { f.isAccessible = true; f.get(o)?.let { if (it !is String) next.add(it) } }; c = c.superclass }
        }
        return null
    }

    @Test fun loops() {
        val lib = com.sun.jna.NativeLibrary.getInstance(System.getenv("AX") ?: return println("AX not set"))
        if (System.getenv("GUARD") == "1") assertTrue(MacParents.guard())
        var n by mutableIntStateOf(0); var end by mutableStateOf(false); var looped = 0; var spoilt = 0; var seen = 0; val said = sortedSetOf<String>(); var win: androidx.compose.ui.awt.ComposeWindow? = null
        val s = com.sun.jna.Memory(4); val w = com.sun.jna.Memory(400)
        fun walk() { val l = lib.getFunction("walk").invokeInt(arrayOf(s, w)); seen += s.getInt(0); if (l > 0) { looped++; said += w.getString(0) } }
        val asker = Thread {
            runCatching {
                repeat(12) { round ->
                    while (win == null) Thread.sleep(50); Thread.sleep(600)
                    val scene = within(win!!, "ComposeSceneAccessibility") ?: error("Compose's page isn't found")
                    fun get(o: Any, m: String) = o.javaClass.declaredMethods.first { it.name.startsWith(m) && it.parameterCount == 0 }.apply { isAccessible = true }.invoke(o)
                    val helper = get(scene, "getAccessibleFocusHelper")!!
                    val root = get((get(scene, "getOwnerAccessibilityList") as List<*>)[0]!!, "getRootAccessible") as Accessible
                    var on: Accessible = root
                    // The page itself has it, or what is in it, one or two down.
                    javax.swing.SwingUtilities.invokeAndWait {
                        repeat(round % 3) { on.accessibleContext?.takeIf { it.accessibleChildrenCount > 0 }?.getAccessibleChild(0)?.let { on = it } }
                        helper.javaClass.declaredMethods.first { it.name == "requestFocusOnAccessible" }.apply { isAccessible = true }.invoke(helper, on)
                    }
                    repeat(4) { walk(); Thread.sleep(20) }; Thread.sleep(150); walk()
                    // The state a stuck app was found in: an element its own parent, or two each other's.
                    spoilt += lib.getFunction("spoil").invokeInt(arrayOf(1 + round % 2)); walk()
                    javax.swing.SwingUtilities.invokeAndWait { win = null; n++ }
                }
            }.onFailure { println("AX $it"); it.printStackTrace() }
            end = true
        }
        asker.start()
        application(exitProcessOnExit = false) {
            if (end) LaunchedEffect(Unit) { exitApplication() }
            // A window of its own each time: what Java keeps of the last is not in the way.
            key(n) { Window({}, title = "parents", focusable = false, state = rememberWindowState(width = 300.dp, height = 200.dp)) {
                win = window
                Box(Modifier.fillMaxSize()) { Box(Modifier.fillMaxSize().focusable()) { Column(Modifier.padding(20.dp)) { BasicText("Channel $n"); Box(Modifier.size(40.dp).focusable()) { BasicText("OK") } } } }
            } }
        }
        println("AX done: $seen elements asked, $spoilt spoilt, $looped of 72 walks without an end; $said")
        assertTrue(seen > 100 && spoilt > 0)
        if (System.getenv("GUARD") == "1") assertEquals(0, looped)
    }
}

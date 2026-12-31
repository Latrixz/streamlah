package com.streamlah

import android.view.InputDevice
import android.view.MotionEvent
import android.view.ViewConfiguration
import kotlin.math.hypot

/**
 * A mouse on a television drags pages and rows as a finger does (Deco, Discord: only some rows went along, and nothing up or down).
 * Compose scrolls by a finger's drag alone and leaves a mouse its wheel, which an air mouse may not have. So a press that moves off
 * soon is given up as the mouse's and goes on as a finger's from where it began: every list goes along with it, in both
 * directions, and glides on when let go. A press that stays is the mouse's as before: a click, or held (a menu, a row arranged).
 */
internal class MouseDrag(private val slop: Float) {
    private var from: MotionEvent? = null
    private var dragging = false

    /** [e] sent on through [send], as itself or as a finger's. */
    fun pass(e: MotionEvent, send: (MotionEvent) -> Boolean): Boolean {
        val action = e.actionMasked
        if (action == MotionEvent.ACTION_DOWN) {
            end()
            // The other buttons have ways of their own; some air mice name no button at all.
            if (e.getToolType(0) == MotionEvent.TOOL_TYPE_MOUSE && e.buttonState and MotionEvent.BUTTON_PRIMARY.inv() == 0) from = MotionEvent.obtain(e)
            return send(e)
        }
        val start = from ?: return send(e)
        if (!dragging) {
            val far = hypot(e.x - start.x, e.y - start.y) > slop
            // Let go far off with no move told in between (a TV too busy to): Compose took that for a click of what was pressed.
            val jumped = far && action == MotionEvent.ACTION_UP
            if (action != MotionEvent.ACTION_MOVE && !jumped) { end(); return send(e) }
            if (!jumped && e.eventTime - start.eventTime > ViewConfiguration.getLongPressTimeout()) { end(); return send(e) }
            if (!far) return send(e)
            dragging = true
            // Taken back from what was pressed: a drag is no click.
            MotionEvent.obtain(e).let { it.action = MotionEvent.ACTION_CANCEL; send(it); it.recycle() }
            finger(start, start, MotionEvent.ACTION_DOWN, send)
            if (jumped) finger(e, start, MotionEvent.ACTION_MOVE, send)
        }
        val done = finger(e, start, action, send)
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) end()
        return done
    }

    private fun end() { from?.recycle(); from = null; dragging = false }

    private fun finger(e: MotionEvent, start: MotionEvent, action: Int, send: (MotionEvent) -> Boolean): Boolean {
        val who = MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_FINGER }
        val at = MotionEvent.PointerCoords().apply { x = e.x; y = e.y; pressure = 1f; size = 1f }
        val f = MotionEvent.obtain(start.eventTime, e.eventTime, action, 1, arrayOf(who), arrayOf(at), e.metaState, 0, 1f, 1f, e.deviceId, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
        return try { send(f) } finally { f.recycle() }
    }
}

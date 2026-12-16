package com.streamlah

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.view.View
import android.view.accessibility.AccessibilityManager
import androidx.core.view.ViewCompat

/**
 * Compose builds its whole accessibility tree again on each change while any accessibility service is on, whatever the
 * service is for. On a TV that is mostly a launcher or a remote's helper (Projectivy, Button Mapper…), which only watch the
 * focus and the keys: on the owner's projector, with Projectivy's and a remote helper's, it took 28% of the main thread
 * as Home was moved along, each press. On a TV where nothing on is a screen reader or another aid that reads the page, Compose
 * is told there is none. It asks again as the accessibility state changes (TalkBack turned on): it is told again only if
 * there is still none.
 */
internal object QuietAccessibility {
    // Aids that read or work the page for a person, whatever they say of their feedback.
    private val aids = listOf("com.google.android.marvin.talkback", "com.android.talkback", "com.google.android.apps.accessibility",
        "com.android.switchaccess", "com.google.android.accessibility", "com.samsung.accessibility", "com.android.cts")
    private const val READS = AccessibilityServiceInfo.FEEDBACK_SPOKEN or AccessibilityServiceInfo.FEEDBACK_BRAILLE or AccessibilityServiceInfo.FEEDBACK_AUDIBLE

    /** Whether what is on needs the page's tree: false where only helpers that watch the focus and keys are. */
    fun needed(m: AccessibilityManager): Boolean {
        if (!m.isEnabled) return false
        if (m.isTouchExplorationEnabled) return true
        return m.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK).any { s ->
            val pkg = s.resolveInfo?.serviceInfo?.packageName.orEmpty()
            s.feedbackType and READS != 0 || aids.any { pkg.startsWith(it) }
        }
    }

    /** Over [root]'s Compose views, now and as the accessibility state changes. */
    fun keep(context: Context, root: View) {
        val m = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager ?: return
        // After Compose's own listener, which forgets the list as the state changes.
        fun apply() { root.post { if (!needed(m)) quiet(root) }; root.postDelayed({ if (!needed(m)) quiet(root) }, 500) }
        val state = AccessibilityManager.AccessibilityStateChangeListener { apply() }
        val touch = AccessibilityManager.TouchExplorationStateChangeListener { apply() }
        fun on() { apply(); m.addAccessibilityStateChangeListener(state); m.addTouchExplorationStateChangeListener(touch) }
        if (root.isAttachedToWindow) on()
        root.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = on()
            override fun onViewDetachedFromWindow(v: View) { m.removeAccessibilityStateChangeListener(state); m.removeTouchExplorationStateChangeListener(touch) }
        })
    }

    /** Compose's list of services on, empty, in each Compose view under [v] (its own field, kept by name in proguard-rules.pro). */
    private fun quiet(v: View) {
        // By what it holds, not its name: R8 renames Compose's classes.
        runCatching {
            val d = ViewCompat.getAccessibilityDelegate(v) ?: return@runCatching
            val f = generateSequence<Class<*>>(d.javaClass) { it.superclass }.firstNotNullOfOrNull { c -> runCatching { c.getDeclaredField("_enabledServices") }.getOrNull() } ?: return@runCatching
            f.isAccessible = true; f.set(d, emptyList<AccessibilityServiceInfo>())
        }
        if (v is android.view.ViewGroup) for (i in 0 until v.childCount) quiet(v.getChildAt(i))
    }
}

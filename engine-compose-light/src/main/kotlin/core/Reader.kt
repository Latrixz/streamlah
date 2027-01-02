package com.streamlah.compose.light

import android.content.Context
import android.graphics.Typeface
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import com.streamlah.compose.light.Says.Slot.Use
import com.streamlah.compose.light.Says.Toggle.Kind
import dev.akash.cs3engine.stubs.Ui
import java.util.IdentityHashMap
import kotlin.math.roundToInt

/**
 * Pieces as the engine's stand-in views in [host], read and named as the computers' Mirror (engine-compose) does, so that a
 * screen is the same on both: a switch takes the words beside it, a glyph the words after it, an arrow that only points
 * on goes. A piece keeps its view while it is there, so that the app's panel keeps its place. [again]: to be read once more.
 */
internal class Reader(private val host: ViewGroup, private val again: () -> Unit) {
    private val views = IdentityHashMap<Piece, HashMap<String, View>>()
    private val used = IdentityHashMap<Piece, HashSet<String>>()
    private val ctx: Context get() = host.context

    /** What lies over the screen last, if anything does. */
    fun over(root: Piece): Says.Over? = top(root)?.says as Says.Over?
    private fun top(p: Piece): Piece? { for (c in p.parts.asReversed()) top(c)?.let { return it }; return p.takeIf { it.says is Says.Over } }

    fun read(root: Piece) {
        used.clear()
        views.values.forEach { all -> all.values.forEach { if (it is LinearLayout) it.removeAllViews() } }
        host.removeAllViews()
        val shown = top(root)
        (if (shown != null) group(shown, false) else build(root))?.let { host.addView(it, LinearLayout.LayoutParams(-1, -2)) }
        views.keys.retainAll(used.keys)
        views.forEach { (p, all) -> all.keys.retainAll(used[p]!!) }
        Ui.changed()
    }

    private inline fun <reified T : View> view(p: Piece, kind: String, make: () -> T): T {
        used.getOrPut(p) { HashSet() } += kind
        return views.getOrPut(p) { HashMap() }.getOrPut(kind, make) as T
    }

    /** Does something as the person did; the screen is read again after, should it have refused (a field that takes only numbers). */
    private fun act(f: () -> Unit) { f(); again() }

    private fun words(p: Piece): List<String> = (if (p.says is Says.Over) emptyList() else listOfNotNull((p.says as? Says.Words)?.text?.takeIf { it.isNotBlank() }) + p.parts.flatMap(::words))
    private fun named(p: Piece): String? = (p.says as? Says.Picture)?.name?.takeIf { it.isNotBlank() } ?: p.parts.firstNotNullOfOrNull(::named)
    private fun own(p: Piece): Boolean = when (val s = p.says) { is Says.Press, is Says.Field, is Says.Range, is Says.Foreign -> true; is Says.Toggle -> s.turn != null; else -> p.pressed != null }
    private fun controls(p: Piece): Boolean = p.parts.any { it.says !is Says.Over && (own(it) || controls(it)) }
    /** The one box or switch in [p] that only shows what pressing [p] turns. */
    private fun inert(p: Piece): Says.Toggle? = ArrayList<Says.Toggle>().also { all ->
        fun walk(x: Piece) { (x.says as? Says.Toggle)?.let { if (it.turn == null) all += it }; x.parts.forEach(::walk) }
        walk(p)
    }.singleOrNull()

    private fun build(p: Piece): View? {
        val press = p.says as? Says.Press
        val click = press?.click ?: p.pressed?.click
        val enabled = press?.enabled ?: p.pressed?.enabled ?: true
        return when (val s = p.says) {
            is Says.Over -> null
            is Says.Picture -> if (click == null) null else icon(p, s.name ?: p.pressed?.label, enabled)
            is Says.Foreign -> s.view.also { (it.parent as? ViewGroup)?.removeView(it) }
            is Says.Words -> if (click != null && s.text.isNotBlank()) button(p, s.text, enabled) else if (s.text.isBlank()) null else view(p, "text") { TextView(ctx) }.apply {
                text = s.text; textSize = s.size; typeface = if (s.bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            }
            is Says.Toggle -> toggle(p, s, "", s.enabled)
            is Says.Field -> field(p, s)
            is Says.Range -> slider(p, s)
            is Says.Slot, is Says.Press, null -> {
                if (click == null) return group(p, false)
                val w = words(p)
                val shows = if (controls(p)) null else inert(p)
                when {
                    shows != null && w.isNotEmpty() -> toggle(p, shows, w.joinToString("  ·  "), enabled)
                    !controls(p) && (press != null || w.size <= 1) -> if (w.isEmpty()) icon(p, named(p) ?: p.pressed?.label, enabled) else button(p, w.joinToString(" "), enabled)
                    else -> group(p, true)?.also { it.isEnabled = enabled }
                }
            }
        }
    }

    private fun press(p: Piece) = act { ((p.says as? Says.Press)?.click ?: (p.says as? Says.Toggle)?.turn ?: p.pressed?.click)?.invoke() }
    private fun button(p: Piece, words: String, on: Boolean): View = view(p, "button") { Button(ctx).apply { setOnClickListener { press(p) } } }.apply { text = words; isEnabled = on }
    /** A button without words; one that says nothing of itself either is only ground that is pressed (a dialog's dimmed edge). */
    private fun icon(p: Piece, name: String?, on: Boolean): View? = if (name.isNullOrBlank()) null else view(p, "icon") { ImageButton(ctx).apply { setOnClickListener { press(p) } } }.apply { contentDescription = name; isEnabled = on }

    private fun toggle(p: Piece, s: Says.Toggle, words: String, on: Boolean): View {
        val turn = { press(p) }
        return when (s.kind) {
            Kind.Switch -> view(p, "switch") { Turn(ctx, turn) }
            Kind.Box -> view(p, "check") { Tick(ctx, turn) }
            Kind.Radio -> view(p, "radio") { One(ctx, turn) }
        }.apply { text = words; isChecked = s.on; isEnabled = on && (s.turn != null || p.says !is Says.Toggle) }
    }

    private fun field(p: Piece, s: Says.Field): View {
        fun slot(u: Use) = p.parts.firstOrNull { (it.says as? Says.Slot)?.use == u }
        val f = view(p, "field") { Field(ctx, { t -> act { (p.says as? Says.Field)?.typed?.invoke(t) } }, { act { (p.says as? Says.Field)?.done?.invoke() } }) }.apply {
            hold { if (text.toString() != s.text) setText(s.text) }
            hint = (slot(Use.Label)?.let(::words).orEmpty().ifEmpty { slot(Use.Hint)?.let(::words).orEmpty() }).joinToString(" ").ifEmpty { null }
            inputType = s.input; isEnabled = s.enabled
        }
        val beside = slot(Use.Beside)?.takeIf(::controls)?.let(::build)
        val under = slot(Use.Under)?.let(::build)
        if (beside == null && under == null) return f
        val line = if (beside == null) f else view(p, "line") { LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL } }.apply { addView(f); addView(beside) }
        return if (under == null) line else view(p, "fieldset") { LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL } }.apply { addView(line); addView(under) }
    }

    private fun slider(p: Piece, s: Says.Range): View {
        val from = s.range.start; val span = (s.range.endInclusive - from).takeIf { it > 0f } ?: 1f
        // Whole numbers (a count, seconds) as themselves, so the number shown is the extension's; else a step, or a hundredth, of the way.
        val whole = from >= 0f && from % 1f == 0f && s.range.endInclusive % 1f == 0f && span > 1f && s.range.endInclusive <= 100_000f
        return view(p, "slider") { Slide(ctx) { v -> act { (p.says as? Says.Range)?.let { it.slid(v); it.done?.invoke() } } } }.apply {
            this.from = from; this.span = span; exact = whole; steps = s.steps
            hold { max = if (whole) s.range.endInclusive.toInt() else if (s.steps > 0) s.steps + 1 else 100; progress = if (whole) s.at.roundToInt() else ((s.at - from) / span * max).roundToInt() }
            isEnabled = s.enabled; contentDescription = null
        }
    }

    /** [p]'s parts, a row where they stand side by side; a lone part gives way to itself unless it is pressed as a whole. */
    private fun group(p: Piece, pressed: Boolean): View? {
        fun says(v: View) = v.javaClass == TextView::class.java
        val all = p.parts.mapNotNull(::build)
        fun arrow(v: View) = says(v) && (v as TextView).text.toString().trim() in ARROWS
        // A glyph beside words or a control ("🔐") stays with the words after it; not a large one ("–" where a figure will be).
        fun glyph(v: View) = says(v) && (v as TextView).let { t -> t.text.none { it.isLetterOrDigit() } && (t.textSize / t.resources.displayMetrics.density < 18f && t.typeface?.isBold != true || t.text.any { it.isSurrogate() }) }
        val first = if (all.size > 1 && all.any { !glyph(it) && !arrow(it) }) ArrayList<View>().also { kept ->
            var held: String? = null
            for (v in all) {
                // An arrow only points on ("›"), however large.
                if (arrow(v)) continue
                if (glyph(v)) { val t = (v as TextView).text.toString().trim(); if (t.isNotEmpty()) held = listOfNotNull(held, t).joinToString(" "); continue }
                if (held != null) firstWords(v)?.let { it.text = "$held ${it.text}"; held = null }
                kept += v
            }
        } else all
        // A slider among words: the first names it, and its figure written beside it is the slider's own.
        val bar = first.singleOrNull { it is Slide } as Slide?
        val shown = if (bar == null) first else {
            val texts = first.filter(::says).map { it as TextView }
            val figure = texts.lastOrNull { it.text.toString().trim() == bar.progress.toString() }
            val name = texts.firstOrNull { it !== figure && it.text.length <= 60 }
            if (name != null) bar.contentDescription = name.text
            first.filterNot { it === figure || it === name }
        }
        // A switch or box with no words of its own is named by the words beside it.
        val bare = shown.singleOrNull { it is CompoundButton }?.takeIf { (it as TextView).text.isNullOrEmpty() } as TextView?
        val beside = if (bare == null) emptyList() else shown.flatMap { v -> if (says(v)) listOf(v as TextView) else onlyWords(v) ?: emptyList() }
        val parts = if (bare != null && beside.isNotEmpty()) {
            bare.text = beside.joinToString("  ·  ") { it.text }
            shown.filterNot { says(it) || onlyWords(it) != null }
        } else shown
        if (parts.isEmpty() && !pressed) return null
        if (parts.size == 1 && !pressed) return parts[0]
        val g = view(p, if (p.across) "row" else "column") { LinearLayout(ctx) }
        g.orientation = if (p.across) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        if (pressed) { g.setOnClickListener { press(p) }; g.contentDescription = named(p) ?: p.pressed?.label } else g.setOnClickListener(null)
        parts.forEach { g.addView(it) }
        return g
    }

    /** The texts of [v], when it is a group of nothing else (a title over its explanation, beside a switch); null otherwise. */
    private fun onlyWords(v: View): List<TextView>? {
        if (v.javaClass != LinearLayout::class.java || v.hasOnClickListeners()) return null
        val out = ArrayList<TextView>()
        for (i in 0 until (v as ViewGroup).childCount) { val c = v.getChildAt(i); if (c.javaClass == TextView::class.java) out += c as TextView else out += onlyWords(c) ?: return null }
        return out
    }

    private fun firstWords(v: View): TextView? = if (v.javaClass == TextView::class.java) v as TextView else if (v.javaClass == LinearLayout::class.java) (v as ViewGroup).let { g -> (0 until g.childCount).firstNotNullOfOrNull { firstWords(g.getChildAt(it)) } } else null

    private companion object { val ARROWS = setOf("›", ">", "→", "❯", "»", "〉", "⟩", "▸", "▶") }
}

private class Turn(c: Context, val turn: () -> Unit) : Switch(c) { override fun performClick(): Boolean { turn(); return true } }
private class Tick(c: Context, val turn: () -> Unit) : CheckBox(c) { override fun performClick(): Boolean { turn(); return true } }
private class One(c: Context, val turn: () -> Unit) : RadioButton(c) { override fun performClick(): Boolean { turn(); return true } }

/** What the reader sets itself ([hold]) isn't the person's. Android's constructors set some too, before [typed] is there. */
private class Field(c: Context, val typed: ((String) -> Unit)?, val done: () -> Unit) : EditText(c) {
    private var holding = false
    fun hold(f: () -> Unit) { holding = true; try { f() } finally { holding = false } }
    override fun setText(text: CharSequence?, type: BufferType?) { super.setText(text, type); if (!holding) typed?.invoke(text?.toString().orEmpty()) }
    override fun onEditorAction(actionCode: Int) { super.onEditorAction(actionCode); done() }
}
private class Slide(c: Context, val slid: ((Float) -> Unit)?) : SeekBar(c) {
    private var holding = false
    var from = 0f; var span = 1f; var exact = false; var steps = 0
    fun hold(f: () -> Unit) { holding = true; try { f() } finally { holding = false } }
    override fun setProgress(progress: Int) {
        super.setProgress(progress)
        if (holding) return
        var at = if (exact) (progress - from) / span else progress.toFloat() / max.coerceAtLeast(1)
        // Compose's slider stops only at its steps.
        if (steps > 0) at = (at * (steps + 1)).roundToInt() / (steps + 1f)
        slid?.invoke(from + at.coerceIn(0f, 1f) * span)
    }
}

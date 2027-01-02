package com.streamlah.compose.light

import android.view.View
import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ComposeNode
import androidx.compose.runtime.CompositionLocalMap
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.MeasurePolicy
import androidx.compose.ui.node.ComposeUiNode

/** What a piece of a screen is, as its stand-in control says it. Null: only a place for others. */
internal sealed interface Says {
    class Words(val text: String, val size: Float, val bold: Boolean) : Says
    class Press(val enabled: Boolean, val click: () -> Unit) : Says
    /** [turn] null: it only shows; what it stands in is pressed. */
    class Toggle(val kind: Kind, val on: Boolean, val enabled: Boolean, val turn: (() -> Unit)?) : Says { enum class Kind { Switch, Box, Radio } }
    class Field(val text: String, val input: Int, val enabled: Boolean, val typed: (String) -> Unit, val done: (() -> Unit)?) : Says
    class Range(val at: Float, val range: ClosedFloatingPointRange<Float>, val steps: Int, val enabled: Boolean, val slid: (Float) -> Unit, val done: (() -> Unit)?) : Says
    class Picture(val name: String?) : Says
    class Foreign(val view: View) : Says
    /** Over the screen, and shown alone while it is there. */
    class Over(val dismiss: () -> Unit) : Says
    /** A part of a field that is given by what it is for. */
    class Slot(val use: Use) : Says { enum class Use { Label, Hint, Beside, Under } }
}

/** One piece of a screen made with Compose: its parts, whether they stand side by side, and what it says. */
internal class Piece : ComposeUiNode {
    val parts = ArrayList<Piece>()
    var says: Says? = null
    override var modifier: Modifier = Modifier
    override var measurePolicy: MeasurePolicy = Stacked
    override var compositionLocalMap: CompositionLocalMap = CompositionLocalMap.Empty
    val across get() = measurePolicy === SideBySide
    /** What is done as it is pressed whole, by its modifier. */
    val pressed: Clicks? get() = modifier.each().lastOrNull { it is Clicks } as Clicks?
}

/** The only two ways pieces stand: under one another (a Column, a Box), or side by side (a Row). */
internal object Stacked : MeasurePolicy
internal object SideBySide : MeasurePolicy

/** Pressed as a whole (Modifier.clickable). */
internal class Clicks(val enabled: Boolean, val label: String?, val click: () -> Unit) : Modifier.Element

/** Puts pieces in and out as Compose says; [changed] once a round of it is done. */
internal class Pieces(root: Piece, private val changed: () -> Unit) : AbstractApplier<Piece>(root) {
    override fun insertTopDown(index: Int, instance: Piece) {}
    override fun insertBottomUp(index: Int, instance: Piece) = current.parts.add(index, instance)
    override fun remove(index: Int, count: Int) { current.parts.subList(index, index + count).clear() }
    override fun move(from: Int, to: Int, count: Int) = current.parts.move(from, to, count)
    override fun onClear() = root.parts.clear()
    override fun onEndChanges() { super.onEndChanges(); changed() }
}

/** A piece that [says] something, with [content] inside it. */
@Composable internal fun Say(says: Says?, modifier: Modifier = Modifier, across: Boolean = false, content: @Composable () -> Unit = {}) =
    ComposeNode<Piece, Pieces>(::Piece, {
        set(says) { this.says = it }
        set(modifier) { this.modifier = it }
        set(across) { measurePolicy = if (it) SideBySide else Stacked }
    }, content)

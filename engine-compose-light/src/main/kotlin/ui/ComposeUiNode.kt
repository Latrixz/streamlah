package androidx.compose.ui.node

import androidx.compose.runtime.CompositionLocalMap
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.MeasurePolicy
import com.streamlah.compose.light.Piece

/** A place in a screen, as the code of Row, Column and Box compiled into an extension makes it. */
interface ComposeUiNode {
    var measurePolicy: MeasurePolicy
    var modifier: Modifier
    var compositionLocalMap: CompositionLocalMap
    companion object {
        val Constructor: () -> ComposeUiNode = { Piece() }
        val SetModifier: ComposeUiNode.(Modifier) -> Unit = { modifier = it }
        val SetMeasurePolicy: ComposeUiNode.(MeasurePolicy) -> Unit = { measurePolicy = it }
        val SetResolvedCompositionLocals: ComposeUiNode.(CompositionLocalMap) -> Unit = { compositionLocalMap = it }
        // Its number has been an Int and a Long: nothing here asks for it.
        val SetCompositeKeyHash: ComposeUiNode.(Any?) -> Unit = {}
        val ApplyOnDeactivatedNodeAssertion: ComposeUiNode.() -> Unit = {}
    }
}

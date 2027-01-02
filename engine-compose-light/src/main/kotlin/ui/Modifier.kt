package androidx.compose.ui

import com.streamlah.compose.light.Clicks

/** Compose's modifiers: of what they say only what makes a piece pressed ([Clicks]) is kept; looks and measures aren't shown. */
interface Modifier {
    infix fun then(other: Modifier): Modifier = if (other === Modifier) this else if (this === Modifier) other else CombinedModifier(this, other)
    interface Element : Modifier
    companion object : Modifier { override fun then(other: Modifier): Modifier = other; override fun toString() = "Modifier" }
}
internal class CombinedModifier(val outer: Modifier, val inner: Modifier) : Modifier

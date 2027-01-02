@file:JvmName("BoxKt")

package androidx.compose.foundation.layout

import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.MeasurePolicy
import com.streamlah.compose.light.Say
import com.streamlah.compose.light.Stacked

interface BoxScope { fun Modifier.align(alignment: Alignment): Modifier; fun Modifier.matchParentSize(): Modifier }
object BoxScopeInstance : BoxScope { override fun Modifier.align(alignment: Alignment) = this; override fun Modifier.matchParentSize() = this }
fun maybeCachedBoxMeasurePolicy(alignment: Alignment, propagateMinConstraints: Boolean): MeasurePolicy = Stacked
@Composable fun Box(modifier: Modifier) = Say(null, modifier)

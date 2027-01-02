@file:JvmName("RowKt")

package androidx.compose.foundation.layout

import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.MeasurePolicy
import com.streamlah.compose.light.SideBySide

interface RowScope { fun Modifier.weight(weight: Float, fill: Boolean = true): Modifier; fun Modifier.align(alignment: Alignment.Vertical): Modifier }
object RowScopeInstance : RowScope { override fun Modifier.weight(weight: Float, fill: Boolean) = this; override fun Modifier.align(alignment: Alignment.Vertical) = this }
@Composable fun rowMeasurePolicy(horizontalArrangement: Arrangement.Horizontal, verticalAlignment: Alignment.Vertical): MeasurePolicy = SideBySide

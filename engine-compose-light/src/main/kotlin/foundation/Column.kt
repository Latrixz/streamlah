@file:JvmName("ColumnKt")

package androidx.compose.foundation.layout

import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.MeasurePolicy
import com.streamlah.compose.light.Stacked

interface ColumnScope { fun Modifier.weight(weight: Float, fill: Boolean = true): Modifier; fun Modifier.align(alignment: Alignment.Horizontal): Modifier }
object ColumnScopeInstance : ColumnScope { override fun Modifier.weight(weight: Float, fill: Boolean) = this; override fun Modifier.align(alignment: Alignment.Horizontal) = this }
@Composable fun columnMeasurePolicy(verticalArrangement: Arrangement.Vertical, horizontalAlignment: Alignment.Horizontal): MeasurePolicy = Stacked

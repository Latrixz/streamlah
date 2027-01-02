@file:JvmName("IconKt")

package androidx.compose.material3

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import com.streamlah.compose.light.Say
import com.streamlah.compose.light.Says

/** Its description, or else its own name, should a button have nothing but it. */
@Composable fun Icon(imageVector: ImageVector, contentDescription: String?, modifier: Modifier = Modifier, tint: Color = Color.Unspecified) = Say(Says.Picture(contentDescription ?: imageVector.name), modifier)

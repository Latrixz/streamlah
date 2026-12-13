package com.streamlah

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import kotlin.test.Test
import kotlin.test.assertTrue

class AmbientTest {
    /** A background made once is drawn as it is each frame, not copied and sent to the graphics chip again (Windows: lag, then a crash). */
    @Test fun bakedOnce() {
        val b = ImageBitmap(64, 36).uploaded()
        assertTrue(b.asSkiaBitmap().isImmutable)
    }
}

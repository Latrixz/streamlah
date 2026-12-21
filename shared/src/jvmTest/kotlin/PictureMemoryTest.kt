package com.streamlah

import com.sun.jna.Memory
import java.lang.ref.WeakReference
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A player's pictures are its buffers themselves ([PictureMemory]): a buffer isn't freed while a picture of it is held, nor for a
 * few seconds after it is put aside (a size changed, the player ended), as one freed under the picture on the screen ended the
 * Windows app in ntdll.
 */
class PictureMemoryTest {
    private fun gc() { repeat(3) { System.gc(); Thread.sleep(50) } }

    @Test fun heldWhileItsPictureIs() {
        org.jetbrains.skia.impl.Library.staticLoad()
        var buffer: Memory? = Memory(16L * 16 * 4)
        val gone = WeakReference(buffer)
        val info = org.jetbrains.skia.ImageInfo(16, 16, org.jetbrains.skia.ColorType.BGRA_8888, org.jetbrains.skia.ColorAlphaType.OPAQUE)
        val image = org.jetbrains.skia.Pixmap.make(info, com.sun.jna.Pointer.nativeValue(buffer!!), 64).let { m -> org.jetbrains.skia.Image.makeFromPixmap(m).also { m.close() } }
        PictureMemory.lend(image, buffer)
        buffer = null
        gc()
        assertNotNull(gone.get(), "the buffer was let go while its picture lived")
        assertNotNull(PictureMemory.lentFor(image))
        image.close()
    }

    @Test fun keptAWhileAfterPutAside() {
        var buffers: List<Memory?>? = List(4) { Memory(1024) }
        val gone = buffers!!.map { WeakReference(it) }
        PictureMemory.retire(buffers)
        buffers = null
        gc()
        assertTrue(gone.all { it.get() != null }, "buffers put aside were let go at once")
        // A few seconds later they are freed, not kept for ever.
        val until = System.currentTimeMillis() + 15_000
        while (gone.any { it.get() != null } && System.currentTimeMillis() < until) { gc(); Thread.sleep(250) }
        assertNull(gone.firstOrNull { it.get() != null }?.get(), "buffers put aside were never let go")
    }
}

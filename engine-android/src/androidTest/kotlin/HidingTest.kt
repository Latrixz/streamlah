package dev.akash.cs3engine.android.ui

import android.app.AlertDialog
import android.view.WindowManager.LayoutParams
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** An extension's dialog kept out of sight leaves the keyboard with the box being typed in. */
class HidingTest {
    @Test fun hiddenDialogLeavesTheKeyboard() {
        val i = InstrumentationRegistry.getInstrumentation()
        i.runOnMainSync {
            val d = AlertDialog.Builder(i.targetContext, android.R.style.Theme_Material_Dialog_Alert).setTitle("Support").setMessage("Words").setPositiveButton("OK", null).create()
            d.create()
            val p = d.window!!.attributes
            assertNotEquals("a dialog with nothing to type in has it", 0, p.flags and LayoutParams.FLAG_ALT_FOCUSABLE_IM)
            Hiding.hide(p)
            assertTrue(Hiding.isHidden(p))
            assertEquals(0, p.flags and LayoutParams.FLAG_ALT_FOCUSABLE_IM)
        }
    }
}

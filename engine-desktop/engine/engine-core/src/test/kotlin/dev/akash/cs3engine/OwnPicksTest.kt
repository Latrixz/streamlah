package dev.akash.cs3engine

import android.app.ActivityManager
import android.content.Context
import java.lang.management.ManagementFactory
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class OwnPicksTest {
    private val context = Context()
    private val prefs = context.getSharedPreferences("StreamPlay", Context.MODE_PRIVATE)
    private val engine = context.getSharedPreferences("cs3engine", Context.MODE_PRIVATE)

    @BeforeTest fun clean() { prefs.edit().clear().apply(); engine.edit().clear().apply() }

    /** What is left of [now] sites at once, of which StreamPlay picked [picked] itself (null: a version that didn't say). */
    private fun left(now: Int, picked: Int?): Int {
        prefs.edit().putInt("provider_concurrency", now).apply { if (picked != null) putInt("provider_concurrency_auto", picked) else remove("provider_concurrency_auto") }.apply()
        OwnPicks.forget(context)
        return prefs.getInt("provider_concurrency", -1)
    }

    @Test fun `StreamPlay's own pick is picked anew, the person's stays`() {
        assertEquals(-1, left(8, 8))
        assertEquals(-1, left(20, 20))
        assertEquals(8, left(8, 40))
        assertEquals(15, left(15, 40))
    }

    @Test fun `one from before it said so is taken away once, and only where it is what a weaker device gets`() {
        assertEquals(-1, left(8, null))
        assertEquals(8, left(8, null))
        engine.edit().clear().apply()
        assertEquals(12, left(12, null))
        assertEquals(8, left(8, null))
    }

    @Test fun `the device's memory is the computer's, what an app may use the heap`() {
        val info = ActivityManager.MemoryInfo().also { ActivityManager().getMemoryInfo(it) }
        val computer = (ManagementFactory.getOperatingSystemMXBean() as com.sun.management.OperatingSystemMXBean).totalMemorySize
        val heap = Runtime.getRuntime().maxMemory()
        assertEquals(maxOf(computer, heap), info.totalMem)
        assertEquals((heap shr 20).toInt(), ActivityManager().memoryClass)
        assertTrue(info.availMem in 1..info.totalMem && !info.lowMemory)
    }
}

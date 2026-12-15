package com.streamlah

import java.io.File
import kotlin.test.*

class DesktopLogTest {
    /** A native crash on Windows leaves no report of Java's: Windows' own events of it name the module and its code (wevtutil's XML). */
    @Test fun windowsEvents() {
        fun crash(app: String, module: String) = "<Event xmlns='http://schemas.microsoft.com/win/2004/08/events/event'><System><Provider Name='Application Error'/><EventID Qualifiers='0'>1000</EventID>" +
            "<TimeCreated SystemTime='2026-12-14T04:29:22.8812345Z'/></System><EventData>" +
            listOf(app, "1.1.0.0", "6740a1b2", module, "10.0.26100.1", "f1e2d3c4", "c0000409", "00000000000a3f2e", "0x1a2c", "0x1db4e0", "C:\\StreamLah\\$app", "C:\\Windows\\System32\\$module", "", "").joinToString("") { if (it.isEmpty()) "<Data/>" else "<Data>$it</Data>" } +
            "</EventData></Event>"
        val hang = "<Event><System><Provider Name='Application Hang'/><EventID Qualifiers='0'>1002</EventID><TimeCreated SystemTime='2026-12-14T04:31:00.1Z'/></System>" +
            "<EventData><Data>StreamLah.exe</Data><Data>1.1.0.0</Data><Data>1f04</Data></EventData></Event>"
        val said = DesktopLog.windowsEvents(crash("StreamLah.exe", "ucrtbase.dll") + "\r\n" + crash("chrome.exe", "chrome.dll") + hang)
        assertEquals(2, said.size, said.joinToString("\n"))
        assertTrue("ucrtbase.dll 10.0.26100.1" in said[0] && "exception c0000409" in said[0] && "2026-12-14T04:29:22 UTC" in said[0] && "System32\\ucrtbase.dll" in said[0] && "process 6700, from C:\\StreamLah\\StreamLah.exe" in said[0], said[0])
        assertTrue("stopped answering" in said[1], said[1])
        assertTrue(DesktopLog.windowsEvents("").isEmpty() && DesktopLog.windowsEvents("Access is denied.").isEmpty())
    }

    /** What a computer keeps to find a crash by: a close that wasn't one, Java's own report of it, errors nothing caught, the engine's faults (not its chatter) and its end. */
    @Test fun keepsWhatACrashLeft() {
        val dir = File(System.getProperty("java.io.tmpdir"), "sl-log-" + System.nanoTime()).apply { mkdirs() }
        val out = System.out; val err = System.err; val handler = Thread.getDefaultUncaughtExceptionHandler()
        // The last run ended without closing, and Java left its report where it was started.
        File(dir, "logs").mkdirs(); File(dir, "logs/running").writeText("")
        val report = File(System.getProperty("java.io.tmpdir"), "hs_err_pid${ProcessHandle.current().pid()}${System.nanoTime() % 1000}.log")
        report.writeText("#\n# A fatal error has been detected by the Java Runtime Environment:\n#\n#  EXCEPTION_ACCESS_VIOLATION (0xc0000005) at pc=0x1\n#\n# Problematic frame:\n# C  [libmpv-2.dll+0x1234]\n#\nCommand Line: com.streamlah.MainKt\n")
        try {
            val log = DesktopLog(dir, "test")
            log.start()
            System.err.println("said on stderr")
            Thread({ throw IllegalStateException("nobody caught this") }).apply { start(); join() }
            val engine = ProcessBuilder("sh", "-c", "echo 'Loading plugin 42'; echo 'java.lang.OutOfMemoryError: Java heap space' >&2; printf '\\tat a.B.c(B.kt:1)\\n' >&2; echo 'fetched https://example.com' >&2; exit 3").start()
            log.engine(engine); engine.waitFor(); Thread.sleep(300)
            val text = log.text()
            assertTrue(text.any { "didn't close as it should" in it }, text.joinToString("\n"))
            assertTrue(text.any { "EXCEPTION_ACCESS_VIOLATION" in it && "libmpv-2.dll" in it }, "the crash's own line")
            assertFalse(report.exists(), "moved into the app's logs")
            assertTrue(text.any { "said on stderr" in it })
            assertTrue(text.any { "nobody caught this" in it })
            assertTrue(text.any { "engine: java.lang.OutOfMemoryError" in it } && text.any { "engine: \tat a.B.c" in it })
            assertFalse(text.any { "example.com" in it || "Loading plugin" in it }, "an extension's chatter stays out")
            assertTrue(text.any { "The engine stopped (exit code 3)" in it })
            log.line("extension: Installing Kisskh 12 (Kisskh) from https://example.com/repo.json")
            assertTrue(log.text().last().endsWith("extension: Installing Kisskh 12 (Kisskh) from https://example.com/repo.json"), "an extension's line, with its time")
        } finally {
            System.setOut(out); System.setErr(err); Thread.setDefaultUncaughtExceptionHandler(handler); report.delete(); dir.deleteRecursively()
        }
    }
}

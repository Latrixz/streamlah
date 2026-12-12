package com.streamlah

import java.io.File
import kotlin.test.*

class DesktopLogTest {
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

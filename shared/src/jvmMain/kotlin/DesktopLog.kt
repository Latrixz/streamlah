package com.streamlah

import java.io.File
import java.io.OutputStream
import java.io.PrintStream

/**
 * What the app said on a computer, kept on it for finding faults (Settings → Advanced → Logs, and saved from there to send):
 * its own output and errors, an error nothing caught, the engine's faults and its stopping, a close that wasn't one,
 * and Java's own report of a crash (hs_err_pid…), which it writes where it was started or in the temporary folder.
 * In `logs/` of the app's folder: app.txt, app.old.txt before it (each up to [MOST]), and the last crash reports.
 * Nothing of it leaves the computer unless it is saved and sent.
 */
class DesktopLog(dir: File, private val version: String) {
    private val logs = File(dir, "logs")
    private val now get() = File(logs, "app.txt")
    private val old get() = File(logs, "app.old.txt")
    private val running get() = File(logs, "running")
    private var out: OutputStream? = null
    private var written = 0L

    /** The app's output into the log, and what was left by the last time it ran. */
    fun start() {
        logs.mkdirs()
        if (now.length() > MOST / 2) turn()
        open()
        val lastRan = running.takeIf { it.exists() }?.lastModified()
        line("StreamLah $version started on ${System.getProperty("os.name")} ${System.getProperty("os.version")} (${System.getProperty("os.arch")}), Java ${System.getProperty("java.version")}, up to ${Runtime.getRuntime().maxMemory() shr 20} MB")
        if (lastRan != null) line("The last time, StreamLah didn't close as it should: it crashed, froze and was ended, or the computer went off")
        crashes(lastRan ?: (System.currentTimeMillis() - 7 * 86_400_000L))
        runCatching { running.writeText("") }
        Runtime.getRuntime().addShutdownHook(Thread { runCatching { running.delete() }; line("StreamLah closed") })
        val err = System.err
        System.setOut(PrintStream(Both(System.out), true, "UTF-8"))
        System.setErr(PrintStream(Both(err), true, "UTF-8"))
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            line("Not caught, in ${t.name}: ${e.stackTraceToString().take(8000)}")
            // Java's own would print it again, into the log: printed where it went before instead.
            if (before != null) before.uncaughtException(t, e) else runCatching { e.printStackTrace(err) }
        }
    }

    /** One line, with its time. */
    @Synchronized fun line(text: String) { write("${java.time.LocalDateTime.now().withNano(0)} $text\n".toByteArray(Charsets.UTF_8)) }

    /** The engine's error output: kept where it is a fault (an extension's chatter isn't), then its end. */
    fun engine(p: Process) {
        Thread({
            var trace = 0
            runCatching { p.errorStream.bufferedReader(Charsets.UTF_8).forEachLine { l ->
                val starts = FAULT.containsMatchIn(l)
                if (starts) trace = 40
                if (starts || (trace > 0 && (l.startsWith("\tat ") || l.startsWith("    at ") || l.startsWith("Caused by") || l.startsWith("\t...")))) { trace--; line("engine: ${l.take(2000)}") }
                else trace = 0
            } }
            val code = runCatching { p.waitFor() }.getOrDefault(-1)
            line("The engine stopped (exit code $code)")
        }, "engine-log").apply { isDaemon = true; start() }
    }

    /** All of it, oldest first, for the Logs page (its last [lines]) or to save. */
    fun text(lines: Int = Int.MAX_VALUE): List<String> = buildList {
        reports().forEach { f -> add("—— ${f.name}"); addAll(runCatching { f.readLines().take(REPORT_LINES) }.getOrDefault(emptyList())) }
        listOf(old, now).filter { it.isFile }.forEach { f -> addAll(runCatching { f.readLines() }.getOrDefault(emptyList())) }
    }.takeLast(lines)

    /** Java's own reports of crashes since [since], the app's or its engine's, moved in here; the last [REPORTS] kept. */
    private fun crashes(since: Long) {
        val places = listOfNotNull(System.getProperty("user.dir"), System.getProperty("java.io.tmpdir"), System.getProperty("compose.application.resources.dir")?.let { File(it).parentFile?.parent }).map(::File).distinct()
        for (d in places) for (f in d.listFiles { f -> f.isFile && f.name.startsWith("hs_err_pid") && f.name.endsWith(".log") }.orEmpty()) {
            if (f.lastModified() < since) continue
            val text = runCatching { f.readText() }.getOrNull() ?: continue
            if (!text.contains("com.streamlah", true) && !text.contains("StreamLah", true)) continue
            val to = File(logs, "crash-${f.lastModified()}.txt")
            if (runCatching { to.writeText(text) }.isSuccess) { runCatching { f.delete() }; line("Java's report of a crash, ${java.time.Instant.ofEpochMilli(f.lastModified())}: ${problem(text)}") }
        }
        reports().dropLast(REPORTS).forEach { it.delete() }
    }
    private fun reports() = logs.listFiles { f -> f.name.startsWith("crash-") }.orEmpty().sortedBy { it.lastModified() }
    /** A crash report's own one line: what went wrong, and in what. */
    private fun problem(text: String) = text.lineSequence().filter { it.startsWith("# ") && (it.contains("EXCEPTION") || it.contains("Problematic frame", true) || it.startsWith("# C ") || it.startsWith("# j ") || it.startsWith("# Out of Memory", true) || it.contains("native memory", true)) }
        .take(3).joinToString(" / ") { it.removePrefix("# ").trim() }.ifEmpty { "(no summary)" }

    private fun open() { runCatching { out = java.io.FileOutputStream(now, true).buffered(); written = now.length() } }
    private fun turn() { runCatching { out?.close() }; out = null; old.delete(); now.renameTo(old) }
    @Synchronized private fun write(b: ByteArray) {
        runCatching {
            if (written + b.size > MOST) { turn(); open() }
            out?.write(b); out?.flush(); written += b.size
        }
    }

    /** What is printed goes where it went, and into the log. */
    private inner class Both(private val was: PrintStream) : OutputStream() {
        private val line = java.io.ByteArrayOutputStream()
        @Synchronized override fun write(b: Int) {
            runCatching { was.write(b) }
            if (b == '\n'.code) { this@DesktopLog.write(line.toByteArray() + '\n'.code.toByte()); line.reset() } else if (line.size() < 8000) line.write(b)
        }
        @Synchronized override fun write(b: ByteArray, off: Int, len: Int) { for (i in off until off + len) write(b[i].toInt()) }
        override fun flush() { runCatching { was.flush() } }
    }

    companion object {
        const val MOST = 2_000_000L
        const val REPORTS = 3
        // A crash report's first part says what happened; its rest is the machine's state.
        const val REPORT_LINES = 120
        val FAULT = Regex("Exception|Error|FATAL|SEVERE|OutOfMemory|StackOverflow")
    }
}

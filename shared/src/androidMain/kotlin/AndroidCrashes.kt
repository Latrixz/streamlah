package com.streamlah

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import java.io.File

/**
 * What the Logs page can't have from Android's log, which starts again with each run: an error nothing caught, kept in a file
 * of the app's own (its last [KEPT]), and Android's own word on how the app's last runs ended (from Android 11: crashed,
 * stopped answering, ended for memory, with what it kept of a native crash or a freeze). Kept on the device; saved only when asked.
 */
object AndroidCrashes {
    private const val KEPT = 3
    @Volatile private var dir: File? = null

    /** Once in the process. */
    @Synchronized fun watch(context: Context, version: String) {
        if (dir != null) return
        val d = File(context.filesDir, "crashes").apply { mkdirs() }
        dir = d
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching {
                File(d, "crash-${System.currentTimeMillis()}.txt").writeText(
                    "${java.time.LocalDateTime.now().withNano(0)} StreamLah $version on Android ${Build.VERSION.RELEASE} (${Build.MANUFACTURER} ${Build.MODEL}): not caught, in ${t.name}\n${e.stackTraceToString().take(16_000)}\n")
                d.listFiles().orEmpty().sortedBy { it.name }.dropLast(KEPT).forEach { it.delete() }
            }
            before?.uncaughtException(t, e)
        }
    }

    /** What was done with extensions lately (its last 40), in a file, as a crash ends the run that knew it. */
    private val lately = ArrayDeque<String>()
    @Synchronized fun note(text: String) {
        val d = dir ?: return
        val line = "${java.time.LocalDateTime.now().withNano(0)} extension: ${text.take(600)}"
        android.util.Log.i("StreamLah", line)
        if (lately.isEmpty()) runCatching { File(d.parentFile, "lately.txt").takeIf { it.isFile }?.readLines()?.takeLast(LATELY)?.let(lately::addAll) }
        lately.addLast(line); while (lately.size > LATELY) lately.removeFirst()
        runCatching { File(d.parentFile, "lately.txt").writeText(lately.joinToString("\n")) }
    }
    fun lately(): List<String> = dir?.let { runCatching { File(it.parentFile, "lately.txt").takeIf { f -> f.isFile }?.readLines() }.getOrNull() }.orEmpty()
    private const val LATELY = 40

    /** The kept crashes, oldest first. */
    fun kept(): List<String> = dir?.listFiles().orEmpty().sortedBy { it.name }.flatMap { f -> listOf("—— ${f.name}") + runCatching { f.readLines() }.getOrDefault(emptyList()) }

    /** How the last runs ended, as Android says, oldest first; with [full], what it kept of a native crash or a freeze. */
    fun endings(context: Context, full: Boolean, pid: Int = 0): List<String> {
        if (Build.VERSION.SDK_INT < 30) return emptyList()
        val m = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        return runCatching { m.getHistoricalProcessExitReasons(context.packageName, pid, 5) }.getOrDefault(emptyList()).reversed().flatMap { x ->
            val head = "${java.time.Instant.ofEpochMilli(x.timestamp)} ended (${x.processName}): ${reason(x.reason)}${x.description?.let { " — $it" }.orEmpty()}, ${x.pss shr 10} MB"
            // A native crash's is a tombstone (a protobuf from Android 12), read as such; an ANR's (and Android 11's) is text.
            val trace = if (full && x.reason in listOf(5 /* CRASH_NATIVE */, 6 /* ANR */)) runCatching {
                val bytes = x.traceInputStream?.use { it.readBytes() } ?: return@runCatching emptyList()
                (if (x.reason == 5) Tombstone.read(bytes) else null) ?: bytes.decodeToString().lineSequence().take(300).toList()
            }.getOrNull().orEmpty() else emptyList()
            listOf(head) + trace
        }
    }
    /**
     * A start that was never seen through: marked as the app's screen opens ([opening]) and cleared once it has been up a while
     * ([settled]) or is left ([left]), so a mark found at the next start is a run that ended on its way up, a crash of Java's or
     * of the system's (a native crash, or killed): what [StartTrouble] shows, with [report]. On a TV that closes at once there is
     * no other way to the Logs page. With [watchOpen] (StreamLah Test) the mark stays the whole time the app is on the screen,
     * for a TV box that restarted itself while it was used (a Mi Box 4 of 2 GB, its own start screen shown).
     */
    private fun startMark(context: Context) = File(context.filesDir, "starting")
    /** The run before, if it ended while marked: its process, when it began, how far it came ([step], the beats) and the device's start then. */
    class FailedStart(val pid: Int, val at: Long, val steps: List<String> = emptyList(), val boot: Long = 0L, val boots: Int = -1, val up: Long = -1L) {
        /** It ended after its start, while used ([watchOpen]). */
        val settled get() = steps.any { it.endsWith(" settled") }
        /**
         * Its screen was put away (Android says so before anything else): the person left it, or the screen went off. Ended
         * after that, it was closed from the recent apps or let go of in the background, not a start that failed.
         */
        val hidden get() = steps.any { it.endsWith(" asked to free memory (20)") } ||
            steps.indexOfLast { it.endsWith(" put away") } > steps.indexOfLast { it.endsWith(" shown") }
        /**
         * The device itself started again since: its own restart, not only the app's. By Android's count of its starts, else by
         * the time it has been up (less now than then); never by the clock, which a phone that comes online sets right: a
         * phone opened without internet, its clock 2 minutes out, was said to have restarted when it hadn't.
         */
        val restarted get() = when {
            boots >= 0 && bootCount() >= 0 -> boots != bootCount()
            up >= 0 -> android.os.SystemClock.elapsedRealtime() < up
            else -> boot > 0 && kotlin.math.abs(bootNow() - boot) > 60_000
        }
    }
    private fun bootNow() = System.currentTimeMillis() - android.os.SystemClock.elapsedRealtime()
    /** How many times the device has started (Android 7 on), or -1. */
    private var bootsRead: Int? = null
    private fun bootCount(): Int = bootsRead ?: (runCatching { android.provider.Settings.Global.getInt(appContext?.contentResolver, android.provider.Settings.Global.BOOT_COUNT) }.getOrNull() ?: -1).also { bootsRead = it }
    private var appContext: Context? = null
    /** One of Android's properties, where an app may read it. */
    private fun prop(key: String) = runCatching { ProcessBuilder("getprop", key).start().inputStream.bufferedReader().readText().trim().takeIf { it.isNotEmpty() } }.getOrNull()
    /** Watch the whole time the app is shown, not only its start (StreamLah Test: an unplugged TV would look the same). */
    @Volatile var watchOpen = false
    /** Where the person is, for the beats. */
    @Volatile var where: () -> String? = { null }

    fun opening(context: Context): FailedStart? {
        appContext = context.applicationContext
        val f = startMark(context)
        // The same process's (the screen made again, turned or restored) is this run's, not one that failed.
        val before = runCatching { f.takeIf { it.isFile }?.readLines()?.let { l -> l[0].trim().split(' ').let { FailedStart(it[0].toInt(), it[1].toLong(), l.drop(1).filter(String::isNotBlank), it.getOrNull(2)?.toLongOrNull() ?: 0L, it.getOrNull(3)?.toIntOrNull() ?: -1, it.getOrNull(4)?.toLongOrNull() ?: -1L) } } }.getOrNull()
            ?.takeIf { it.pid != android.os.Process.myPid() && !installedSince(context, it.at) && (watchOpen || !it.settled && (!it.hidden || failedHow(context, it.pid))) && !closedByPerson(context, it) }
        begin(context, f)
        return before
    }
    /** Installed after that run began (an update, Make it faster on a TV): Android closes the app for it, and what failed in the version before is past. */
    private fun installedSince(context: Context, at: Long) = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime > at }.getOrDefault(false)
    /**
     * Android says the run of [pid] crashed, crashed in native code, didn't answer or failed to start: a run put away that ended
     * so is still shown. One put away and let go of for memory isn't (a Xiaomi's, frozen behind another app 1 s after Home was
     * drawn and ended 25 s later at 33 MB: its onStop never came, nor the request to free memory that says it was hidden).
     */
    private fun failedHow(context: Context, pid: Int): Boolean {
        if (Build.VERSION.SDK_INT < 30) return false
        val m = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        return runCatching { m.getHistoricalProcessExitReasons(context.packageName, pid, 1).any { it.reason in 4..7 } }.getOrDefault(false)
    }
    /** The person closed it, as Android says of [run]'s own process (from Android 11). */
    private fun closedByPerson(context: Context, run: FailedStart): Boolean {
        if (Build.VERSION.SDK_INT < 30) return false
        val m = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        return runCatching { m.getHistoricalProcessExitReasons(context.packageName, run.pid, 1).any { closedByPerson(it.reason, it.description, run.steps) } }.getOrDefault(false)
    }
    /** Shown again after it was left: watched again, with [watchOpen]. */
    fun back(context: Context) { if (watchOpen && mark == null) { begin(context, startMark(context)); step("back") } }
    /** Up a while: the start went well. Watched on, slower, with [watchOpen]; else no more. */
    fun settled(context: Context) { if (watchOpen) { step("settled"); calm = true } else left(context) }
    /** Left (another app, the TV asleep): nothing failed. */
    fun left(context: Context) = synchronized(this) { mark = null; beating?.cancel(); beating = null; runCatching { startMark(context).delete() } }

    /**
     * How far a start came, kept in its mark as it goes: Android before 11 says nothing of how a run ended (killed for memory,
     * or for not answering), so the next start tells it from this: the last step reached, and each second (each five, once
     * settled) the memory free, the app's own, whether its main thread still answers and where the person was.
     */
    fun step(name: String) = synchronized(this) { if (mark != null) { if (steps.size < 12 || name == "put away" || name == "shown") steps += "+${secs()} $name"; writeMark() } }
    private var mark: File? = null
    private var markAt = 0L
    private val steps = ArrayList<String>()
    private val beats = ArrayDeque<String>()
    @Volatile private var calm = false
    private var beating: java.util.Timer? = null
    @Volatile private var mainAt = 0L
    private fun secs() = "%.1fs".format(java.util.Locale.ROOT, (System.currentTimeMillis() - markAt) / 1000.0)
    private fun writeMark() { val f = mark ?: return; runCatching { f.writeText((listOf("${android.os.Process.myPid()} $markAt ${bootNow()} ${bootCount()} ${android.os.SystemClock.elapsedRealtime()}") + steps + beats + listOfNotNull(stuck)).joinToString("\n")) } }
    /** Where the main thread was the last time it was late (two seconds or more): its calls, inmost first, names as shrunk (read back by the build's mapping). */
    private var stuck: String? = null
    private val pluginFile = Regex("""/plugins/(?:oat/[^/ ]+/)?([^/ ]+)\.(?:cs3|odex|vdex)""")
    private fun stuckAt(late: Long): String? = runCatching {
        val frames = android.os.Looper.getMainLooper().thread.stackTrace
        val framework = Regex("^(android\\.|java\\.|javax\\.|sun\\.|dalvik\\.|libcore\\.|com\\.android\\.)")
        fun short(e: StackTraceElement) = "${e.className}.${e.methodName}:${e.lineNumber}"
        // The first two whatever they are (waiting on a lock, a file, the collector), then the app's own (Streamlah's, which say
        // where: a Mi Box 4's held 4 s in kotlinx's JSON had its own cut off behind the library's), else the rest not Android's.
        val ours = frames.drop(2).filter { it.className.startsWith("com.streamlah") }
        val shown = frames.take(2).map(::short) + (ours.ifEmpty { frames.drop(2).filter { !framework.containsMatchIn(it.className) } }).take(10).map(::short)
        "+${secs()} main stuck ${"%.1f".format(java.util.Locale.ROOT, late / 1000.0)}s at " + shown.joinToString(" < ")
    }.getOrNull()
    private fun begin(context: Context, f: File) = synchronized(this) {
        if (mark == null) { markAt = System.currentTimeMillis(); steps.clear(); beats.clear(); stuck = null; calm = false }
        mark = f; writeMark()
        if (beating != null) return@synchronized
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        mainAt = System.currentTimeMillis()
        var tick = 0
        var held = false
        var looked = false
        var extensions: Int? = null
        var counted = 0
        beating = java.util.Timer("start-beat", true).apply {
            schedule(object : java.util.TimerTask() {
                override fun run() {
                    // The main thread asked each second, written each second or each five.
                    val now = System.currentTimeMillis(); val late = now - mainAt
                    main.post { mainAt = System.currentTimeMillis() }
                    // The main thread held six seconds once, 15 s in, to see the report say where (debug.streamlah 1024).
                    if (!held && watchOpen && now - markAt > 15_000 && Probe.on(1024)) { held = true; main.post { Thread.sleep(6_000) } }
                    // A native crash on purpose, 15 s in, to see the report say its calls (debug.streamlah 2048).
                    if (watchOpen && now - markAt > 15_000 && Probe.on(2048)) android.os.Process.sendSignal(android.os.Process.myPid(), 11)
                    // Late two seconds or more: what holds it, looked at once each time it is late, and kept until it is late again.
                    // Not on Android 9 and before: asking for another thread's calls stops it, and a Mi Box 4 busy freeing memory
                    // couldn't, so the app stood still for good (Android's own record of a run that doesn't answer says where).
                    if (late < 2_000) looked = false
                    else if (!looked && android.os.Build.VERSION.SDK_INT > 28) { looked = true; stuckAt(late)?.let { held -> synchronized(this@AndroidCrashes) { if (mark != null) { stuck = held; writeMark() } } } }
                    if (calm && tick++ % 5 != 0) return
                    val m = runCatching { ActivityManager.MemoryInfo().also(am::getMemoryInfo) }.getOrNull()
                    val rss = runCatching { File("/proc/self/statm").readText().trim().split(' ')[1].toLong() * 4096 shr 20 }.getOrDefault(-1L)
                    val rt = Runtime.getRuntime()
                    val on = runCatching { where() }.getOrNull()?.let { ", on $it" }.orEmpty() + runCatching { Shared.doing() }.getOrNull()?.let { "; $it" }.orEmpty()
                    // Extensions loaded now (each its code in the app's memory): their files the process has open, or their compiled code (oat/).
                    // Counted every sixth line written (half a minute, settled), its lines looked at for "/plugins/" before the pattern: a pattern made for each
                    // line of thousands, every second, was two minutes of a Mi Box 4's time in 25 minutes.
                    if (counted++ % 6 == 0) extensions = runCatching { File("/proc/self/maps").useLines { l -> l.filter { "/plugins/" in it }.mapNotNull { pluginFile.find(it)?.groupValues?.get(1) }.toSet().size } }.getOrNull()
                    val ext = extensions?.let { ", $it extensions" }.orEmpty()
                    // What the app's drawing holds of the graphics memory (its textures and screens), which the Java and native counts leave out.
                    val gfx = runCatching { am.getProcessMemoryInfo(intArrayOf(android.os.Process.myPid()))[0].getMemoryStat("summary.graphics")?.toLong()?.shr(10) }.getOrNull()?.let { ", gfx $it" }.orEmpty()
                    val line = "+${secs()} free ${m?.availMem?.shr(20)} MB${if (m?.lowMemory == true) " (low)" else ""}, app $rss MB (java ${(rt.totalMemory() - rt.freeMemory()) shr 20}/${rt.maxMemory() shr 20}, native ${android.os.Debug.getNativeHeapAllocatedSize() shr 20}$gfx), main ${"%.1f".format(java.util.Locale.ROOT, late / 1000.0)}s$ext$on"
                    synchronized(this@AndroidCrashes) { if (mark == null) { cancel(); return }; beats.addLast(line); while (beats.size > 6) beats.removeFirst(); writeMark() }
                    // What fills it, counted once, only when asked (debug.streamlah 256): writing the count stood a Mi Box 4 still
                    // for long enough that it never finished, and the app ended with it.
                    if (calm && watchOpen && Probe.on(256)) HeapLook.maybe(context, 0.0)
                }
            }, 1000L, 1000L)
        }
    }
    /** Android asks the app to give back memory: a kill for memory comes after. */
    fun trimmed(level: Int) = step("asked to free memory ($level)")

    /**
     * What is known of a start that failed, for a QR code (at most [most] bytes): the app and the device, the error nothing
     * caught (its kept file from that run), how Android says the run ended (from Android 11), and the run's last faults in
     * Android's log (a native crash says itself there: "Fatal signal").
     */
    fun report(context: Context, version: String, failed: FailedStart, most: Int): String {
        val mem = runCatching { ActivityManager.MemoryInfo().also { (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(it) }.totalMem shr 20 }.getOrDefault(0L)
        val head = listOf(
            "StreamLah $version, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE}), ${Build.SUPPORTED_ABIS.joinToString("/")}, $mem MB",
            "start ${java.time.Instant.ofEpochMilli(failed.at)}, installed ${runCatching { java.time.Instant.ofEpochMilli(context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime).truncatedTo(java.time.temporal.ChronoUnit.MINUTES) }.getOrNull()}, storage free ${runCatching { context.filesDir.usableSpace shr 20 }.getOrDefault(-1L)} MB",
        ) + (if (failed.restarted) listOf("the device itself restarted since (up from ${java.time.Instant.ofEpochMilli(bootNow()).truncatedTo(java.time.temporal.ChronoUnit.SECONDS)})") else emptyList()) +
            // Android alone can start again with the device up (its own start screen shown): its system or screen's process gone.
            listOf("device up ${android.os.SystemClock.elapsedRealtime() / 60_000} min" + listOf("sys.boot.reason", "sys.system_server.start_count", "sys.system_server.start_elapsed").mapNotNull { k -> prop(k)?.let { "$k $it" } }.joinToString("") { ", $it" }) +
            failed.steps.takeLast(18)
        // The error of that run: kept as crash-<when>.txt, from its start on.
        val crash = dir?.listFiles().orEmpty().filter { (it.name.removePrefix("crash-").removeSuffix(".txt").toLongOrNull() ?: 0L) >= failed.at }.maxByOrNull { it.name }
            ?.let { f -> runCatching { f.readLines() }.getOrDefault(emptyList()) }?.let(::shortTrace).orEmpty()
        // That run's own ending; a web page's process of ours (WebView's) ends with it, and was said in its place.
        val ending = (endings(context, false, failed.pid).lastOrNull() ?: endings(context, false).lastOrNull())?.let { listOf(it) }.orEmpty()
        var read = -1
        val log = runCatching {
            val p = ProcessBuilder("logcat", "-d", "-v", "brief", "-t", "4000", "--pid=${failed.pid}").redirectErrorStream(true).start()
            // With the Java error kept, its lines in the log say it again: only what else there is (a native crash's).
            p.inputStream.bufferedReader().useLines { l -> read = 0; l.onEach { read++ }.filter { x -> x.startsWith("F/") || x.contains("Fatal signal") || crash.isEmpty() && (x.startsWith("E/AndroidRuntime") || x.startsWith("E/") && x.contains("Exception") || x.contains("OutOfMemory")) }.toList() }
                .takeLast(12).map { it.replace(Regex("""\(r8-map-id-[0-9a-f]+:"""), "(:") }
        }.getOrDefault(emptyList())
        // A native crash's calls: written by Android's crash_dump (a process of its own, so not under that run's pid) to the
        // crash log, after a line naming the run's pid. Each as its library and function, without the app's folder.
        val native = runCatching {
            val p = ProcessBuilder("logcat", "-d", "-b", "crash", "-v", "brief", "-t", "600").redirectErrorStream(true).start()
            val lines = p.inputStream.bufferedReader().readLines()
            val at = lines.indexOfLast { it.contains("pid: ${failed.pid},") }
            if (at < 0) emptyList() else lines.drop(at).filter { Regex("""#\d+ pc """).containsMatchIn(it) }.take(14).map { l ->
                val f = l.substringAfter("#").trim()
                "#" + f.substringBefore(" pc ") + " " + f.substringAfter(" pc ").trim().split(Regex("\\s+"), 2).let { parts -> parts.getOrElse(1) { parts[0] } }.replace(Regex("""^\S*/"""), "").replace(Regex("""\(BuildId: [0-9a-f]+\)"""), "").trim().take(110)
            }
        }.getOrDefault(emptyList())
        // Nothing in the log is a word too: no native crash (if it could be read).
        val said = (if (log.isNotEmpty()) listOf("log:") + log else listOf(if (read > 0) "log: nothing of a crash in $read lines" else "log: none of that run")) + (if (native.isNotEmpty()) listOf("native:") + native else emptyList())
        val heap = runCatching { HeapLook.kept(context).takeIf { it.isFile && it.lastModified() >= failed.at }?.readLines() }.getOrNull().orEmpty()
        // A native crash's calls matter more than every beat before it: only the last three beats are kept then, so it fits.
        val beatsSeen = head.filter { " free " in it && " MB, app " in it }
        val shortHead = if (native.isEmpty()) head else head - beatsSeen.dropLast(3).toSet()
        val all = shortHead + crash.ifEmpty { listOf("no Java error kept") } + ending + heap + said
        // Cut to what a code holds, whole letters only.
        val text = all.joinToString("\n") { it.trim().let { l -> l.take(if (" main stuck " in l) 700 else 300) } }
        val bytes = text.encodeToByteArray()
        return if (bytes.size <= most) text else bytes.copyOf(most).decodeToString().trimEnd('\uFFFD')
    }
    /**
     * A stack trace to its point: what was thrown and each cause, each with its first line and then its first lines of
     * StreamLah's, CloudStream's, an extension's or Kotlin's own (Android's own calls are the same in every crash). The id of
     * the build's shrinking (R8's "r8-map-id-…", on every line) is said once, at the end, for reading the names back.
     */
    private fun shortTrace(lines: List<String>): List<String> {
        val out = ArrayList<String>(); var kept = 0; var first = true; var map: String? = null
        val ours = Regex("^at (com\\.streamlah|com\\.lagradost|dev\\.akash|kotlin|kotlinx|app\\.|com\\.[a-z]+\\.(cloudstream|extension))")
        for (l in lines.drop(1)) {
            var t = l.trim()
            Regex("\\(r8-map-id-([0-9a-f]+):(\\d+)\\)").find(t)?.let { m -> map = m.groupValues[1]; t = t.replace(m.value, ":" + m.groupValues[2]) }
            if (t.startsWith("at ")) { if (first || (kept < 6 && ours.containsMatchIn(t))) { out += t; kept++ }; first = false }
            else if (t.startsWith("...")) continue
            else { out += t; kept = 0; first = true }
        }
        map?.let { out += "map ${it.take(12)}" }
        return out
    }

    private fun reason(r: Int) = when (r) {
        1 -> "exited itself"; 2 -> "a signal"; 3 -> "low memory"; 4 -> "crash"; 5 -> "native crash"; 6 -> "not answering"; 7 -> "failed to start"
        8 -> "dependency died"; 9 -> "too much memory or work"; 10 -> "the person stopped it"; 11 -> "the person asked"; 12 -> "the system"; 13 -> "other"; 14 -> "frozen"; 15 -> "package changed"
        else -> "unknown ($r)"
    }
}

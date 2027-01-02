package com.streamlah

import java.util.concurrent.TimeUnit

/** The time zone was given to the app as it was started, not found by Java. Read before anything asks for a zone (Java then writes the one it found there). */
internal val zoneGiven = java.lang.management.ManagementFactory.getRuntimeMXBean().inputArguments.any { it.startsWith("-Duser.timezone=") }

/** Java keeps the time zone it found first: forgotten, it is asked of the system again. One given with -Duser.timezone stays. */
internal fun zoneAgain() { if (!zoneGiven) runCatching { System.clearProperty("user.timezone"); java.util.TimeZone.setDefault(null) } }

/** Whether a pattern of the time ("h:mm a", "h:mm tt", "HH:mm") is a 12-hour one; what is quoted in it is words. */
internal fun twelveIn(pattern: String) = 'h' in pattern.replace(Regex("'[^']*'"), "")

/** Whether this computer's clock is a 12-hour one: the choice made in its settings, else its region's way. */
internal fun computer12(): Boolean {
    val os = System.getProperty("os.name")
    if (os.startsWith("Mac")) {
        if (asked("defaults", "read", "-g", "AppleICUForce24HourTime")?.trim() == "1") return false
        if (asked("defaults", "read", "-g", "AppleICUForce12HourTime")?.trim() == "1") return true
    }
    if (os.startsWith("Windows")) asked("reg", "query", "HKCU\\Control Panel\\International", "/v", "sShortTime")?.substringAfter("REG_SZ", "")?.trim()?.takeIf { it.isNotEmpty() }?.let { return twelveIn(it) }
    val f = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT, java.util.Locale.getDefault(java.util.Locale.Category.FORMAT))
    return (f as? java.text.SimpleDateFormat)?.toPattern()?.let(::twelveIn) ?: false
}

/** What a small command of the system's answers; null where it fails or takes longer than a moment. */
private fun asked(vararg command: String): String? = runCatching {
    val p = ProcessBuilder(*command).redirectError(ProcessBuilder.Redirect.DISCARD).start()
    if (!p.waitFor(2, TimeUnit.SECONDS)) { p.destroyForcibly(); return null }
    if (p.exitValue() != 0) null else p.inputStream.bufferedReader().readText()
}.getOrNull()

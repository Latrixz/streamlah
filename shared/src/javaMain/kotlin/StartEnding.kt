package com.streamlah

/**
 * Whether the person closed the run that Android says ended so ([reason], its ApplicationExitInfo's number, and [description]),
 * from what the run kept of itself ([steps]): swiped away or stopped in Settings (10, 11), or cleared by the phone's own cleaner, as
 * Xiaomi's "Clean all" is (13, "OneKeyClean": Streamlah Test on a 23076RA4BC, cleared from the recent apps with its screen still
 * counted as shown, said at each next start that it had closed by itself). Not where nothing was drawn yet, nor where its main
 * thread hadn't answered for a while: closed because it stood still, which is a failure to be told of.
 */
fun closedByPerson(reason: Int, description: String?, steps: List<String>): Boolean {
    if (reason != 10 && reason != 11 && !(reason == 13 && description?.contains("Clean") == true)) return false
    if (steps.none { it.endsWith(" drawn") || it.endsWith(" back") }) return false
    val late = steps.lastOrNull { " free " in it && ", main " in it }?.let { Regex(""", main ([0-9.]+)s""").find(it) }?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0
    return late < 5.0
}

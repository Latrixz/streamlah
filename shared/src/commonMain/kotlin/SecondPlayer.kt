package com.streamlah

/**
 * The second of two built-in players (mpv on Android, ExoPlayer the first): chosen in Settings › Player for every video
 * ([Prefs.secondPlayer]), or switched to in the player's menu for the one playing. Not in the app: downloaded once it is chosen.
 */
interface SecondPlayer {
    /** The first's name and its own, as they are written. */
    val firstName: String
    val name: String
    /** Downloaded, and ready to play. */
    val here: Boolean
    /** How far its download is, 0 to 1; null while none goes. */
    val downloading: Float?
    /** What its download is, in MB. */
    val megabytes: Int
    /** Downloads it, once; [done] is told null, or what went wrong. */
    fun download(done: (String?) -> Unit)
    /** Its download let go: the first plays again. */
    fun remove()
    /** [p], one of [Platform.rememberPlayer]'s, plays with this one now. */
    fun plays(p: Player): Boolean
    /** [p], one of [Platform.rememberPlayer]'s, plays on with the other player from where it is; false where it can't. */
    fun swap(p: Player): Boolean
}

package dev.akash.cs3engine.ui

import java.io.File

/**
 * The spec's pop-up rules, as the platforms ask them about a window of an extension that has no screen open:
 * a background call's, or one the person waits on. [ExtensionUi] answers; hosts call on their main thread.
 */
interface Popups {
    /**
     * What to do with [plugin]'s window; [holdsPage]: it has a web page in it; [unseen]: its extension made it
     * invisible (alpha 0, or a side of a pixel or less), so no one reads it. See [Sorting].
     */
    fun sort(plugin: File, holdsPage: Boolean, unseen: Boolean = false): Sorting

    /**
     * [plugin]'s background window holding a page, parked since [sort] answered [Sorting.Later]: [Sorting.Drop]
     * while a call of its extension still runs (the call waits on it: a bot check), else [Sorting.Keep] (a promotion).
     * [check]: it says it is a site's check, which Home's call waits for the person with ([Sorting.Hold]).
     */
    fun sortPage(plugin: File, check: Boolean = false): Sorting

    /** StreamLah: [plugin]'s window that [sortPage] answered [Sorting.Hold] waits, out of sight, for the person. */
    fun held(plugin: File) {}

    /** StreamLah: [plugin]'s held window went by itself: its extension closed it (the site let it through). */
    fun heldGone(plugin: File) {}

    /** [plugin]'s kept windows are now [titles], newest first; [added] is the title of the one just kept, if one was. */
    fun kept(plugin: File, titles: List<String>, added: String?)

    /** [plugin]'s window was dismissed as if the person closed it, for [reason] (`page`). */
    fun dropped(plugin: File, reason: String)

    /** [plugin]'s window shows as the platform draws it, for [why]: the rules couldn't hold it (Android: `thread`). */
    fun escaped(plugin: File, why: String)
}

/** How a window of an extension with no screen open is handled. */
sealed interface Sorting {
    /** The person waits on the extension: the window shows in [session], which the app opens (`uiOpened`). */
    class Show(val session: UiSession) : Sorting

    /** A page a call of its extension waits on: dismissed as if closed (`popupDropped`). SkyStream's own bot checks cover the site. */
    data object Drop : Sorting

    /**
     * StreamLah: a site's check ([looksLikeCheck]) that Home waits on: out of sight, but alive, until the person opens it
     * ([ExtensionUi.openCheck]), it passes by itself, or nobody comes ([ExtensionUi.leaveCheck]). One of an extension's at a time.
     */
    data object Hold : Sorting

    /** Anything else (support, donate, a promo, a notice): kept out of sight for the Support button (`popupKept`). */
    data object Keep : Sorting

    /** A page in the background: parked out of sight, then sorted again in [afterMs] with [Popups.sortPage] (the spec's §7). */
    data class Later(val afterMs: Long) : Sorting
}

/** StreamLah: whether a window with these [words] on it (its page's title among them) is a site asking whether one is a person, not a promotion. */
fun looksLikeCheck(words: List<String>): Boolean = words.any { CHECK_WORDS.containsMatchIn(it) }
private val CHECK_WORDS = Regex("verif|captcha|cloudflare|human|robot|just a moment|security check|ddos-guard", RegexOption.IGNORE_CASE)

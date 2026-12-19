package eu.kanade.tachiyomi.source

import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga

/**
 * Tsundoku's (extensions-lib 1.6, NovelSourcery's novel extensions, WTR-LAB's among them): a source told what is read
 * and kept. Never called here; its extensions only need it to be.
 */
interface SourceTracker {
    val supportsChapterTracking: Boolean get() = true
    val supportsFavoritesTracking: Boolean get() = false
    suspend fun onChaptersRead(manga: SManga, changedChapters: List<SChapter>, allChapters: List<SChapter>, categories: List<String>) = Unit
    suspend fun onChaptersUnread(manga: SManga, changedChapters: List<SChapter>, allChapters: List<SChapter>, categories: List<String>) = Unit
    suspend fun onFavorited(manga: SManga, categories: List<String>) = Unit
    suspend fun onUnfavorited(manga: SManga, categories: List<String>) = Unit
}

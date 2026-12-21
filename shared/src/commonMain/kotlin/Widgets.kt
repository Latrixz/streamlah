package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import kotlinx.serialization.Serializable

/**
 * The home screen's widgets (Android's): Continue watching / reading and Music. The app works out what Continue shows
 * ([widgetShelf]) and the platform keeps it, with its pictures, for the widget to draw while the app is closed
 * ([Platform.showWidgets]). Never what is in a private space, nor anything NSFW: the home screen is for anyone to see.
 */
@Serializable data class WidgetTitle(val key: String, val name: String, /** Where it is, and how much is left: a line each ([watchedLine]). */ val lines: List<String>,
    /** How far, 0 to 1. */ val part: Float, /** A manga or a novel. */ val reading: Boolean,
    /** Its wide picture (the episode's, else the title's) and its poster, kept by the platform as files. */ val wide: String?, val poster: String?,
    /** For the pictures' request headers. */ val title: Title)

/** What the widgets show, and their words in the app's language (the widget can't ask the app, which may not be running). */
@Serializable data class WidgetShelf(val titles: List<WidgetTitle>, val words: Map<String, String>, /** The person's accent, ARGB. */ val accent: Int, val rtl: Boolean)

/** How many titles the widget is given: a tall one shows four of them, of the kind it is set to. */
const val WIDGET_TITLES = 12

/** What a Continue widget shows ([WidgetShelf.words]'s keys say it). */
enum class WidgetShows(val word: String) { All("All"), Watching("Watching"), Reading("Reading"); val label get() = tr(word) }

/** What the home screen's Continue widget shows now: Keep watching's titles, newest first. Null while a private space is open: the widget keeps what it had. */
fun Store.widgetShelf(): WidgetShelf? {
    if (space != null) return null
    val adult = saved.installed.filter { it.info.forAdults }.flatMapTo(HashSet()) { i -> i.sources.map { it.id } }
    val titles = keepWatching().asSequence().filter { it.title.source !in adult }.take(WIDGET_TITLES).map { p ->
        val part = if (p.durationMs > 0) (p.positionMs.toFloat() / p.durationMs).coerceIn(0f, 1f) else 0f
        WidgetTitle(p.title.key, p.title.name, watchedLine(p, part), if (p.caughtUp) 1f else part, p.title.read,
            p.art ?: p.backdrop ?: p.title.poster, coverOf(p.title) ?: p.title.poster ?: p.art, p.title)
    }.toList()
    val words = mapOf(
        "continue" to tr("Watching and reading"), "watching" to tr("Keep watching"), "reading" to tr("Keep reading"),
        "none" to tr("Nothing to continue"), "open" to tr("Open"), "music" to tr("Music"), "silent" to tr("Nothing playing"),
        "play" to tr("Play"), "pause" to tr("Pause"), "next" to tr("Next song"), "previous" to tr("Previous song"),
    )
    return WidgetShelf(titles, words, Ink.pandan.toArgb(), Lang.rtl)
}

/**
 * A Continue widget's own choices, as it is put on the home screen (and, from Android 12, as it is changed): what it shows,
 * and how it looks. The widget's, kept on this device with it; not the person's.
 */
@Composable
fun WidgetOptions(shows: WidgetShows, posters: Boolean, clear: Boolean, done: (WidgetShows, Boolean, Boolean) -> Unit) {
    val type = LocalType.current
    var s by remember { mutableStateOf(shows) }; var hide by remember { mutableStateOf(!posters) }; var through by remember { mutableStateOf(clear) }
    Column(Modifier.fillMaxSize().ground().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp)) {
        Txt(tr("Continue widget"), type.title, maxLines = 2)
        Txt(tr("What it shows"), type.small, Modifier.padding(top = 24.dp, bottom = 10.dp))
        SlidingChoice(WidgetShows.entries.map { it.label }, s.ordinal, Modifier.fillMaxWidth(), height = 44.dp, fill = true) { s = WidgetShows.entries[it] }
        Spacer(Modifier.height(16.dp))
        @Composable fun line(text: String, on: Boolean, flip: () -> Unit) =
            Row(Modifier.fillMaxWidth().pressable(onClick = flip).padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Txt(text, type.label, Modifier.weight(1f), maxLines = 2); Spacer(Modifier.width(12.dp)); Toggle(on)
            }
        line(tr("Hide posters"), hide) { hide = !hide }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Ink.line))
        line(tr("See-through background"), through) { through = !through }
        Spacer(Modifier.height(24.dp))
        Button(tr("Done"), look = Look.Primary, modifier = Modifier.fillMaxWidth()) { done(s, !hide, through) }
    }
}

/** [WidgetOptions] in a window of its own (Android's, as a widget is put on the home screen), in the app's looks and language. */
@Composable
fun WidgetSetup(store: Store, shows: WidgetShows, posters: Boolean, clear: Boolean, done: (WidgetShows, Boolean, Boolean) -> Unit) {
    val dark = androidx.compose.foundation.isSystemInDarkTheme()
    remember(store.ready, store.prefs.room, store.prefs.accent, store.prefs.theme, dark) { Ink.use(store.prefs, dark, false, if (store.prefs.timed) store.platform.hour in 7..18 else !dark) }
    LaunchedEffect(store.ready, store.language) { if (store.ready) Lang.use(store.language) }
    CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(store.platform.hasWindow, store.prefs.letters)) {
        if (!store.ready) Box(Modifier.fillMaxSize().ground()) else
            androidx.compose.runtime.key(Lang.code) { WidgetOptions(shows, posters, clear, done) }
    }
}

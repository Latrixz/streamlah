package com.streamlah

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Asked once on each device, before Home ([Store.asksLanguages]), as the owner chose (board first-launch-language, A; jeckson, Discord):
 * the app's language and the subtitles', both filled in, so OK at once or Back goes on with them. What is chosen is seen at once.
 */
@Composable
fun LanguageChoice(nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val go = remember { FocusRequester() }
    val back = rememberLineFocus(nav, go)
    store.platform.BackHandler(nav.sheet == null) { store.languagesChosen() }
    Box(Modifier.fillMaxSize().ground().profileGlow(Ink.pandan, .5f)) {
        Column(Modifier.fillMaxSize().scrolls().clearOfTop().navigationBarsPadding().padding(start = 24.dp, end = 24.dp, top = 76.dp, bottom = 24.dp), Arrangement.spacedBy(12.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
            Txt(tr("Choose your language"), type.hero.copy(fontSize = if (wide) 34.sp else 30.sp, lineHeight = if (wide) 40.sp else 36.sp, textAlign = TextAlign.Center), maxLines = 3)
            Txt(tr("For the app, and for subtitles when a video has them."), type.body.copy(textAlign = TextAlign.Center), Modifier.widthIn(max = 460.dp), maxLines = 3)
            LanguageLines(store.prefs.languages, nav, back, Modifier.padding(top = 14.dp, bottom = 10.dp).widthIn(max = 460.dp)) { store.chooseLanguages(it) }
            Button(tr("Continue to the app"), null, Look.Primary, Modifier.focusRequester(go)) { store.languagesChosen() }
            Txt(tr("You can change this any time in {1}.", tr("Settings")), type.small.copy(textAlign = TextAlign.Center), Modifier.padding(top = 6.dp).widthIn(max = 460.dp), maxLines = 3)
        }
        Logo(if (wide) 44.dp else 36.dp, Modifier.clearOfTop().padding(start = if (wide) 28.dp else 12.dp, top = if (wide) 20.dp else 10.dp))
    }
}

/** The app's language and the subtitles', a line each, their lists opening over the page. */
@Composable
fun LanguageLines(now: Languages, nav: Nav, back: LineFocus, modifier: Modifier = Modifier, set: (Languages) -> Unit) {
    val store = LocalStore.current
    val app = now.app ?: appLanguage(store.platform.language)
    Column(modifier) {
        ChoiceRow(tr("App language"), appLanguages[app].orEmpty(), Icons.globe, Hue.teal, End.First, back.line("app")) {
            back.at("app")
            nav.sheet = Sheet(tr("App language"), null, appLanguages.map { (code, name) -> name to { set(now.copy(app = code)) } }, appLanguages.keys.indexOf(app), find = tr("Search languages"))
        }
        ChoiceRow(tr("Subtitles"), now.subs?.let { languageWord(it) } ?: tr("Off"), Icons.captions, Hue.blue, End.Last, back.line("subs")) {
            back.at("subs")
            // Those most read first, then the rest by name.
            val all = listOf(null) + (listOfNotNull(now.subs, subtitlesFor(app)) + commonLanguages).distinct().let { top -> top + languagesOf.keys.filter { it !in top }.sortedBy { languageWord(it) } }
            nav.sheet = Sheet(tr("Subtitles"), null, all.map { l -> (l?.let { languageWord(it) } ?: tr("Off")) to { set(now.copy(subs = l)) } }, all.indexOf(now.subs), find = tr("Search languages"))
        }
    }
}

/** A line as Settings has them, in a card of its own page: its picture, its name, what it is set to and the way in. */
@Composable
internal fun ChoiceRow(name: String, value: String, icon: ImageVector, hue: Color, end: End, modifier: Modifier = Modifier, onClick: () -> Unit) =
    CompositionLocalProvider(LocalEnd provides end) { Pick(name, false, value, modifier = Modifier.parted(end.after, 62.dp).then(modifier), icon = Icons.forward, lead = { SettingIcon(icon, hue) }, onClick = onClick) }

/** Where the focus of a remote or keyboard goes back to as a sheet closes: the line that opened it. */
@Stable class LineFocus {
    private val all = HashMap<String, FocusRequester>()
    internal var last: String? = null
    fun of(name: String) = all.getOrPut(name) { FocusRequester() }
    fun line(name: String) = Modifier.focusRequester(of(name))
    fun at(name: String) { last = name }
}

/** [first] takes the focus as the page comes; the line pressed has it back once its sheet, or the page's own panel ([open]), is gone. */
@Composable
fun rememberLineFocus(nav: Nav, first: FocusRequester, open: Boolean = false): LineFocus {
    val store = LocalStore.current
    val lines = remember { LineFocus() }
    val over = open || nav.sheet != null
    if (store.platform.keys) LaunchedEffect(over) { if (!over) (lines.last?.let(lines::of) ?: first).take() }
    return lines
}

/** The profile page's light, in [colour], from the top at [x] of its width: painted as far down as it reaches, so that no edge of it shows. */
fun Modifier.profileGlow(colour: Color, x: Float, reach: Float = .9f) = drawBehind {
    val far = size.width * reach
    if (far > 0f) drawRect(Brush.radialGradient(listOf(colour.copy(alpha = .2f), Color.Transparent), Offset(size.width * x, 0f), far), size = Size(size.width, minOf(size.height, far)))
}

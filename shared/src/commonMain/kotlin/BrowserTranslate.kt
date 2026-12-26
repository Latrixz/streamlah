package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.serialization.Serializable

/*
 * The Browser's offer to translate a page (the board browser-translate.html): every page that isn't in the language it translates
 * into offers itself, in a card with the download offer (a computer's under its keys, a phone's above the dock, a television's in
 * its corner); Always for a language, Never for a language or a site; Settings › Browser › Translate holds all of it.
 */

/** Pages translated without asking: never, those in the languages chosen ([BrowserPrefs.alwaysTranslate]), or every one. */
@Serializable enum class AutoTranslate(val word: String) {
    Never("Never"), Chosen("Languages I choose"), Every("Every page");
    val label get() = tr(word)
}

/** The page's own label of its language (its html's lang, else its meta's) and the start of its words, for [pageLanguage]. */
internal const val PAGE_LANGUAGE = """(function(){var l=(document.documentElement.lang||'').trim();if(!l){var m=document.querySelector('meta[http-equiv="content-language" i]');if(m)l=(m.content||'').split(',')[0].trim()}var t=(document.title||'')+' '+((document.body&&document.body.innerText)||'').slice(0,2000);return JSON.stringify([l,t])})()"""

/** The language most of [text]'s letters are written in, where its script tells it (Korean, Japanese, Chinese, Arabic, Thai…); null for Latin's, which many share. */
internal fun scriptLanguage(text: String): String? {
    val n = HashMap<String, Int>()
    for (c in text) {
        if (!c.isLetter()) continue
        val k = when (c.code) {
            in 0xAC00..0xD7AF, in 0x1100..0x11FF, in 0x3130..0x318F -> "ko"
            in 0x3040..0x30FF -> "kana"
            in 0x4E00..0x9FFF, in 0x3400..0x4DBF -> "han"
            in 0x0600..0x06FF, in 0x0750..0x077F, in 0xFB50..0xFDFF, in 0xFE70..0xFEFF -> "ar"
            in 0x0E00..0x0E7F -> "th"
            in 0x1000..0x109F, in 0xAA60..0xAA7F -> "my"
            in 0x0400..0x04FF -> "ru"
            in 0x0900..0x097F -> "hi"
            in 0x0B80..0x0BFF -> "ta"
            in 0x0980..0x09FF -> "bn"
            in 0x0590..0x05FF -> "he"
            in 0x0370..0x03FF -> "el"
            else -> "latin"
        }
        n[k] = (n[k] ?: 0) + 1
    }
    val all = n.values.sum()
    if (all < 20) return null
    // Kana among its Chinese characters: Japanese; Chinese characters alone: Chinese.
    val kana = n.remove("kana") ?: 0; val han = n.remove("han") ?: 0
    if (kana > 0 && kana * 10 >= han) n["ja"] = kana + han else if (han > 0) n["zh"] = han
    n.remove("latin")
    val (k, c) = n.maxByOrNull { it.value } ?: return null
    // Most of its letters, or near enough (a page's menus and names are often English).
    return k.takeIf { c * 10 >= all * 3 }
}

/**
 * The language a page is in, as the translator's codes have it: its own label, unless its letters plainly say another (a page of
 * Arabic labelled "en", as sites made from one template are); its letters' where it has no label; null where neither tells.
 */
internal fun pageLanguage(label: String, text: String): String? {
    val said = label.takeIf { it.isNotBlank() }?.let(::deviceTranslateCode)
    val seen = scriptLanguage(text) ?: return said
    return if (said != null && (said == seen || said.startsWith("zh") && seen == "zh")) said else seen
}

/** The page's language [page] is another than [to], the one translated into. */
internal fun otherLanguage(page: String, to: String) = page != to && !(page.substringBefore('-') == to.substringBefore('-') && !page.startsWith("zh"))

/** What the offer does. */
class TranslateOfferDoes(val translate: () -> Unit, val language: () -> Unit, val away: () -> Unit, val always: () -> Unit, val neverLanguage: () -> Unit, val neverSite: () -> Unit)

/**
 * The offer: "Translate this page?", from its language into the one chosen (pressed, another chosen), Translate and Not now;
 * under ⋯, Always translate it, Never offer for it, Never offer on this site.
 */
@Composable
internal fun TranslateOffer(from: String, to: String, always: Boolean, tv: Boolean, does: TranslateOfferDoes, modifier: Modifier) {
    val type = LocalType.current
    val first = remember { FocusRequester() }
    if (tv) LaunchedEffect(Unit) { first.take() }
    var more by remember { mutableStateOf(false) }
    Column(modifier.overPage(RoundedCornerShape(22.dp)).padding(14.dp).focusGroup(), Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(30.dp).background(Ink.pandan.copy(alpha = .16f), RoundedCornerShape(15.dp)), Alignment.Center) { Icon(Icons.translate, 15.dp, Ink.pandan) }
            Txt(tr("Translate this page?"), type.label, Modifier.weight(1f), 1)
            SmallKey(Icons.dots, tr("More"), more) { more = !more }
            SmallKey(Icons.close, tr("Not now"), false) { does.away() }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Txt(from, type.small.copy(color = Ink.ivory, fontWeight = FontWeight.Bold), Modifier.background(Color.White.copy(alpha = .08f), RoundedCornerShape(12.dp)).padding(horizontal = 10.dp, vertical = 5.dp), 1)
            Txt("→", type.small, maxLines = 1)
            Row(Modifier.clip(RoundedCornerShape(12.dp)).pressable(12.dp, onClick = does.language).background(Ink.pandan.copy(alpha = .14f), RoundedCornerShape(12.dp)).padding(horizontal = 10.dp, vertical = 5.dp)
                .semantics { contentDescription = tr("Translate pages into") }, Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
                Txt(to, type.small.copy(color = Ink.pandan, fontWeight = FontWeight.Bold), maxLines = 1); Txt("▾", type.small.copy(color = Ink.pandan), maxLines = 1)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(tr("Translate"), Icons.translate, Look.Primary, Modifier.weight(1f).focusRequester(first)) { does.translate() }
            Button(tr("Not now"), null, Look.Plain) { does.away() }
        }
        if (more) Column(Modifier.fillMaxWidth().background(Color.White.copy(alpha = .05f), RoundedCornerShape(12.dp)).padding(4.dp)) {
            OfferLine(if (always) Icons.check else Icons.translate, tr("Always translate {1}", from), always, does.always)
            OfferLine(Icons.close, tr("Never offer for {1}", from), false, does.neverLanguage)
            OfferLine(Icons.close, tr("Never offer on this site"), false, does.neverSite)
        }
    }
}

@Composable
private fun SmallKey(icon: androidx.compose.ui.graphics.vector.ImageVector, said: String, lit: Boolean, onClick: () -> Unit) =
    Box(Modifier.size(32.dp).clip(RoundedCornerShape(16.dp)).pressable(16.dp, onClick = onClick).background(if (lit) Color.White.copy(alpha = .14f) else Color.White.copy(alpha = .06f), RoundedCornerShape(16.dp))
        .semantics { contentDescription = said }, Alignment.Center) { Icon(icon, 15.dp) }

@Composable
private fun OfferLine(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String, lit: Boolean, onClick: () -> Unit) {
    val type = LocalType.current
    val shape = RoundedCornerShape(9.dp)
    Row(Modifier.fillMaxWidth().heightIn(min = 38.dp).clip(shape).pressable(9.dp, onClick = onClick).underMouse(Color.Transparent, shape).padding(horizontal = 10.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Icon(icon, 15.dp, if (lit) Ink.pandan else Ink.mute)
        Txt(text, type.small.copy(color = if (lit) Ink.pandan else Ink.ivory, fontWeight = FontWeight.Medium), Modifier.weight(1f), 2)
    }
}

/** A language's name as the offer and Settings say it: in the app's language ("Japanese"), else its own. */
internal fun languageSaid(code: String) = tongueOf(code)?.label ?: tongueName(code)

/** Settings' Translate on their own: never, the languages chosen, or every page. */
internal fun chooseAutoTranslate(store: Store, nav: Nav) {
    val all = AutoTranslate.entries
    nav.sheet = Sheet(tr("Translate on their own"), null, all.map { a -> a.label to { store.setPrefs { it.copy(browser = it.browser.copy(autoTranslate = a)) } } }, all.indexOf(store.prefs.browser.autoTranslate))
}

/** Settings' list of languages (Always translated, or Never offered): one pressed is taken off; Add a language adds one. */
internal fun editLanguages(store: Store, nav: Nav, title: String, of: (BrowserPrefs) -> List<String>, set: (BrowserPrefs, List<String>) -> BrowserPrefs) {
    val now = of(store.prefs.browser)
    nav.sheet = Sheet(title, if (now.isEmpty()) tr("None") else null,
        now.map { code -> tr("Remove {1}", languageSaid(code)) to { store.setPrefs { p -> p.copy(browser = set(p.browser, of(p.browser) - code)) } } } +
            (tr("Add a language") to {
                val left = browserLanguages(deviceTranslateCode(store.platform.language)).filter { it.first !in of(store.prefs.browser) }
                nav.sheet = Sheet(tr("Add a language"), null, left.map { (code, name) -> name to { store.setPrefs { p -> p.copy(browser = set(p.browser, (of(p.browser) + code).distinct())) } } })
            }))
}

/** Settings' Never offered on these sites: one pressed is taken off. */
internal fun editSites(store: Store, nav: Nav) {
    val now = store.prefs.browser.neverOfferSites
    nav.sheet = Sheet(tr("Never offered on these sites"), if (now.isEmpty()) tr("None") else null,
        now.map { site -> tr("Remove {1}", site) to { store.setPrefs { p -> p.copy(browser = p.browser.copy(neverOfferSites = p.browser.neverOfferSites - site)) } } })
}

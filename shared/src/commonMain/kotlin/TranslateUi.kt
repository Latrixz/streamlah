package com.streamlah

/** The language chosen to translate into, as written in it ("العربية"); the app's own says so. */
fun targetName(p: Prefs) = if (p.translateTo in appLanguages) appLanguages[p.translateTo]!! else tr("As the app ({1})", appLanguages[Lang.code] ?: Lang.code)

/** What translates, as the person chose it: Google Translate, or their own AI (its model's name). */
fun translatorName(store: Store) = ownAiOf(store.prefs, store.saved.keys)?.model ?: tr("Google Translate")

/** Where the person's own AI is, as said to them: its address without its scheme. */
private fun aiPlace(a: OwnAi) = a.address.removePrefix("http://").removePrefix("https://").substringBefore('/')

/** What translates: Google Translate, free, or the person's own AI; theirs not set up yet, they are taken to where it is. */
fun chooseTranslator(store: Store, nav: Nav) {
    val k = store.saved.keys
    val ready = k.aiAddress.isNotBlank() && k.aiModel.isNotBlank()
    nav.sheet = Sheet(tr("Translate with"), tr("Manga pages, novels and subtitles are translated by the one in use"),
        listOf(tr("Google Translate") to { store.setPrefs { it.copy(translator = "") } },
            (if (ready) tr("Your own AI ({1})", k.aiModel) else tr("Your own AI")) to {
                if (ready) store.setPrefs { it.copy(translator = "ai") } else { nav.openSetting(Part.Services); store.notice = tr("Add your own AI under Translation") }
            }),
        if (store.prefs.translator == "ai" && ready) 1 else 0)
}

/** Which language to translate into: as the app, or any of its languages, each written in itself. */
fun chooseTarget(store: Store, nav: Nav, then: () -> Unit = {}) {
    val all = appLanguages.keys.toList()
    nav.sheet = Sheet(tr("Translate into"), null,
        listOf(tr("As the app ({1})", appLanguages[Lang.code] ?: Lang.code) to { store.setPrefs { it.copy(translateTo = "") }; then() }) +
            all.map { code -> appLanguages[code]!! to { store.setPrefs { it.copy(translateTo = code) }; then() } },
        if (store.prefs.translateTo in appLanguages) 1 + all.indexOf(store.prefs.translateTo) else 0)
}

/**
 * Translation of manga pages ([manga]) or of novels turned off, or on: asked first, as what is read is sent to Google.
 * Where it is on, the language can be changed there too.
 */
fun turnTranslate(store: Store, nav: Nav, manga: Boolean) {
    val on = if (manga) store.prefs.mangaTranslate else store.prefs.novelTranslate
    fun set(v: Boolean) = store.setPrefs { if (manga) it.copy(mangaTranslate = v) else it.copy(novelTranslate = v) }
    if (on) {
        nav.sheet = Sheet(tr("Translation"), tr("Translated into {1}", targetName(store.prefs)),
            listOf(tr("Show the original") to { set(false) }, tr("Translate into") to { chooseTarget(store, nav) }, tr("Translate with") to { chooseTranslator(store, nav) }))
        return
    }
    val ai = ownAiOf(store.prefs, store.saved.keys)
    nav.sheet = if (ai != null) Sheet(tr("Translate with your own AI?"),
        if (manga) tr("The words on each page are read on this device and sent to your own AI at {1}; the pages themselves aren't sent. A translated page is ready a moment after the original.", aiPlace(ai))
        else tr("Each chapter's words are sent to your own AI at {1}.", aiPlace(ai)),
        listOf(tr("Leave it off") to {}, tr("Translate into {1}", targetName(store.prefs)) to { set(true) }, tr("Another language") to { chooseTarget(store, nav) { set(true) } }, tr("Translate with") to { chooseTranslator(store, nav) }))
    else Sheet(tr("Translate with Google?"),
        if (manga) tr("The words on each page are read on this device and sent to Google Translate, free and without an account; the pages themselves aren't sent. A translated page is ready a moment after the original.")
        else tr("Each chapter's words are sent to Google Translate, free and without an account."),
        listOf(tr("Leave it off") to {}, tr("Translate into {1}", targetName(store.prefs)) to { set(true) }, tr("Another language") to { chooseTarget(store, nav) { set(true) } }))
}

package com.streamlah

/** The language chosen to translate into, as written in it ("العربية"); the app's own says so. */
fun targetName(p: Prefs) = if (p.translateTo in translateLanguages) translateLanguages[p.translateTo]!! else tr("As the app ({1})", appLanguages[Lang.code] ?: Lang.code)

/** What translates, as the person chose it: Google Translate, or their own AI (its model's name). */
fun translatorName(store: Store) = ownAiOf(store.prefs, store.saved.keys)?.model ?: tr("Google Translate")

/** Where the person's own AI is, as said to them: its address without its scheme. */
internal fun aiPlace(a: OwnAi) = a.address.removePrefix("http://").removePrefix("https://").substringBefore('/')

/** What translates: Google Translate, free, or the person's own AI; theirs not set up yet, they are taken to where it is. */
fun chooseTranslator(store: Store, nav: Nav) {
    val k = store.saved.keys
    val ready = k.aiAddress.isNotBlank() && k.aiModel.isNotBlank()
    // A model on this device, where one can run here: chosen before one is downloaded, its page opens to get one.
    val local = store.models.inUse
    val device = if (store.platform.deviceAi == null) emptyList() else listOf((if (local != null) tr("On this device ({1})", local.label) else tr("On this device")) to {
        if (local != null) store.models.use(local) else nav.openSetting(Part.Models)
    })
    val chosen = when { store.prefs.translator == "ai" && ready -> 1 + device.size; store.prefs.translator == DEVICE && local != null -> 1; else -> 0 }
    nav.sheet = Sheet(tr("Translate with"), tr("Manga pages, novels, subtitles and lyrics are translated by the one in use"),
        listOf(tr("Google Translate") to { store.setPrefs { it.copy(translator = "") } }) + device + listOf(
            (if (ready) tr("Your own AI ({1})", k.aiModel) else tr("Your own AI")) to {
                if (ready) store.setPrefs { it.copy(translator = "ai") } else { nav.openSetting(Part.Services); store.notice = tr("Add your own AI under Translation") }
            }),
        chosen)
}

/** How the person's own AI translates: natural, literal, or as a novel is written. */
fun chooseStyle(store: Store, nav: Nav) {
    nav.sheet = Sheet(tr("Translation style"), tr("How your own AI writes what it translates"),
        AiStyle.entries.map { s -> s.label to { store.setPrefs { it.copy(aiStyle = s.key) } } },
        AiStyle.of(store.prefs.aiStyle).ordinal)
}

/** Which language to translate into: as the app, or any of its languages, each written in itself. */
fun chooseTarget(store: Store, nav: Nav, then: () -> Unit = {}) {
    val all = translateLanguages.keys.toList()
    nav.sheet = Sheet(tr("Translate into"), null,
        listOf(tr("As the app ({1})", appLanguages[Lang.code] ?: Lang.code) to { store.setPrefs { it.copy(translateTo = "") }; then() }) +
            all.map { code -> translateLanguages[code]!! to { store.setPrefs { it.copy(translateTo = code) }; then() } },
        if (store.prefs.translateTo in translateLanguages) 1 + all.indexOf(store.prefs.translateTo) else 0)
}

/** How a manga's pages are read: on this device, or online by Google Lens ([Prefs.pagesOnline]). */
fun pagesReaderName(online: Boolean) = if (online) tr("Online with Google Lens") else tr("On this device")

/** Where a manga's words are read: this device, or Google Lens online (their pictures sent to Google, so said first). */
fun choosePagesReader(store: Store, nav: Nav) {
    nav.sheet = Sheet(tr("Read the pages"), tr("Google Lens reads more languages than this device, Arabic among them. Each page's picture is sent to Google, free and without an account."),
        listOf(pagesReaderName(false) to { store.setPrefs { it.copy(pagesOnline = false) } }, pagesReaderName(true) to { store.setPrefs { it.copy(pagesOnline = true) } }),
        if (store.prefs.pagesOnline) 1 else 0)
}

/** Pages in a language this device can't read (Arabic on Android): read online by Google Lens, where the person agrees. */
fun offerLens(store: Store, nav: Nav) {
    if (!store.platform.readsOnline) { store.notice = tr("This device can't read this title's language"); return }
    nav.sheet = Sheet(tr("Read these pages with Google Lens?"), tr("This device can't read this title's language. Google Lens can, online: each page's picture is sent to Google, free and without an account."),
        listOf(tr("Not now") to {}, tr("Read them with Google Lens") to { store.setPrefs { it.copy(pagesOnline = true) } }))
}

/**
 * Translation of manga pages ([manga]) or of novels turned off, or on: asked first, as what is read is sent to Google.
 * Where it is on, the language can be changed there too.
 */
fun turnTranslate(store: Store, nav: Nav, manga: Boolean) {
    val on = if (manga) store.prefs.mangaTranslate else store.prefs.novelTranslate
    fun set(v: Boolean) = store.setPrefs { if (manga) it.copy(mangaTranslate = v) else it.copy(novelTranslate = v) }
    if (on) {
        val styled = ownAiOf(store.prefs, store.saved.keys) != null
        nav.sheet = Sheet(tr("Translation"), tr("Translated into {1}", targetName(store.prefs)),
            listOf(tr("Show the original") to { set(false) }, tr("Translate into") to { chooseTarget(store, nav) }, tr("Translate with") to { chooseTranslator(store, nav) }) +
                (if (styled) listOf(tr("Style: {1}", AiStyle.of(store.prefs.aiStyle).label) to { chooseStyle(store, nav) }) else emptyList()))
        return
    }
    val ai = ownAiOf(store.prefs, store.saved.keys)
    // Read by Google Lens: the pages themselves are sent, and said to be.
    val lens = manga && store.prefs.pagesOnline && store.platform.readsOnline
    nav.sheet = if (ai != null && ai.onDevice) Sheet(tr("Translate on this device?"),
        if (lens) tr("Each page's picture is sent to Google Lens, which reads its words; they are translated on this device.")
        else if (manga) tr("The words on each page are read and translated on this device; nothing is sent. A translated page is ready a moment after the original.")
        else tr("Each chapter is translated on this device; nothing is sent."),
        listOf(tr("Leave it off") to {}, tr("Translate into {1}", targetName(store.prefs)) to { set(true) }, tr("Another language") to { chooseTarget(store, nav) { set(true) } }, tr("Translate with") to { chooseTranslator(store, nav) }))
    else if (ai != null) Sheet(tr("Translate with your own AI?"),
        if (lens) tr("Each page's picture is sent to Google Lens, which reads its words, and the words to your own AI at {1}. A translated page is ready a moment after the original.", aiPlace(ai))
        else if (manga) tr("The words on each page are read on this device and sent to your own AI at {1}; the pages themselves aren't sent. A translated page is ready a moment after the original.", aiPlace(ai))
        else tr("Each chapter's words are sent to your own AI at {1}.", aiPlace(ai)),
        listOf(tr("Leave it off") to {}, tr("Translate into {1}", targetName(store.prefs)) to { set(true) }, tr("Another language") to { chooseTarget(store, nav) { set(true) } }, tr("Translate with") to { chooseTranslator(store, nav) }))
    else Sheet(tr("Translate with Google?"),
        if (lens) tr("Each page's picture is sent to Google Lens, which reads its words, and the words to Google Translate, free and without an account. A translated page is ready a moment after the original.")
        else if (manga) tr("The words on each page are read on this device and sent to Google Translate, free and without an account; the pages themselves aren't sent. A translated page is ready a moment after the original.")
        else tr("Each chapter's words are sent to Google Translate, free and without an account."),
        listOf(tr("Leave it off") to {}, tr("Translate into {1}", targetName(store.prefs)) to { set(true) }, tr("Another language") to { chooseTarget(store, nav) { set(true) } }))
}

package com.streamlah

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import coil3.Image
import coil3.request.ImageRequest

/** The most bytes of a text file chosen ([Platform.pickText]). A backup with bookmarks' pictures, private spaces and many extensions passes 20 MB: at that limit it was let go of without a word. */
const val TEXT_FILE_MOST = 200_000_000

/** What each system provides. Everything else is shared. */
interface Platform {
    val isTv: Boolean
    /** An app swiped away among those open can go on playing here, so whether its music does is the person's (Android's phones and tablets). */
    val swipedAway: Boolean get() = false
    /** Swiped away, the music stops ([MusicHere.stops]). */
    fun musicStops(on: Boolean) {}
    /** Moved about in with keys, so something always has the focus; and whether it shows, as keys were used last. */
    val keys: Boolean get() = isTv || hasWindow
    val keyed: Boolean get() = isTv
    /** Whether a mouse may be pointed with here: always but on a TV, where only once one is plugged in or seen moving. */
    val mouse: Boolean get() = true
    /** A mouse's pointer moved over the app: a TV's air mouse that never said it was one. */
    fun mouseSeen() {}
    /** What moves the focus for a computer's arrow keys. */
    var onArrow: ((androidx.compose.ui.focus.FocusDirection) -> Unit)?
        get() = null
        set(_) {}
    /** A computer: the keys the window got with nothing focused, for the player while it is open (it takes the focus back). */
    var loose: ((androidx.compose.ui.input.key.KeyEvent) -> Boolean)?
        get() = null
        set(_) {}
    /** Where the window's own buttons lie over the page. */
    val topBar: androidx.compose.ui.unit.Dp get() = androidx.compose.ui.unit.Dp(0f)
    /** Little memory: smaller pictures and fewer kept. */
    val lowMemory: Boolean
    /** Graphics' Auto draws the lighter look here too, beside TVs and devices short of memory: a 3 GB Android phone lagged with the full one. */
    val lightByDefault: Boolean get() = false
    /** The player can draw anime upscaling ([Upscale]): its pictures go through the graphics chip, which is strong enough. */
    val upscales: Boolean get() = false
    /** ... but not strong enough for Anime4K's networks: one pass is all ([Upscaling.simple]), with nothing to choose between. */
    val upscalesSimply: Boolean get() = false
    /** A second built-in player to choose, downloaded once chosen (mpv on Android, beside ExoPlayer); null where there is only the one. */
    val secondPlayer: SecondPlayer? get() = null
    /** Streamed video kept on the disk while it is being watched; null where the player can't. */
    val videoCache: VideoCache? get() = null
    /**
     * How many Nuvio scrapers run at once, each a script engine of its own with what it fetched, unless the person chose ([Turning.scrapers]):
     * as Raven (Discord) found them to go, 18-24 on a phone, 8-10 on a TV; fewer where memory is small.
     */
    val scriptsAtOnce: Int get() = when { lowMemory -> 8; isTv -> 10; else -> 20 }
    /** How many of the person's other sources are asked at once for a title ([Store.elsewhere]): each runs requests of its own in the engine. */
    val sourcesAtOnce: Int get() = when { lowMemory -> 2; isTv -> 4; else -> 8 }
    /** How many searches may run at once in the extensions' engine, where it is a part of the app and its threads take the app's own room (an iPhone); no bound where it isn't. */
    val engineAtOnce: Int get() = Int.MAX_VALUE
    /** Whether the engine has room for another extension: an iPhone's Java closes the app where it can reserve no more. */
    val engineRoom: Boolean get() = true
    /** An extension stays loaded in the engine once installed; false where the engine's memory is small (an iPhone's 512 MB), loaded at first use there. */
    val keepsInstalled: Boolean get() = true
    /** CloudStream extensions' code is converted for this device's engine the first time and at each update (computers and iPhone): the most of what loading one takes. */
    val converts: Boolean get() = false
    suspend fun engine(request: String): String
    /** Runs Tachiyomi (Mihon) manga extensions: asked and answered as JSON; null where this device has none. */
    suspend fun manga(request: String): String? = null
    /** Manga extensions run here. */
    val reads: Boolean get() = false
    /**
     * Android hasn't compiled the app here: installed by hand (no profile came with it, as the app's own updates bring), it runs in
     * Android's interpreter, several times slower, until the device lies idle long enough, which a TV switched off at the wall may never do.
     */
    suspend fun uncompiled(): Boolean = false
    /** The app installed again over itself, the same version, its compiled code's profile beside it: Android asks first, and compiles it as it installs. */
    fun compileHere() {}
    /**
     * Streamlah TV, the televisions' own app: films, shows, anime, shorts and music only. Manga, novels and audiobooks, and the
     * Browser's tab, aren't shown or run here ([Lite]); what the person has of them is kept and synced on, never taken away.
     */
    val lite: Boolean get() = false
    /** They are their .jar builds here (a computer's or an iPhone's JVM), not their .apk. */
    val readsJars: Boolean get() = false
    /**
     * CloudStream extensions' own settings (their SharedPreferences), by store: each key's value with its type before it
     * ("s:", "i:", "l:", "f:", "b:", "S:" for a set joined with U+0000). Null where they can't be read.
     */
    suspend fun extensionPrefs(): Map<String, Map<String, String>>? = null
    /** Sets them in [store] (a null value takes the key away): true when the engine has them now, false when it takes them at its next start. */
    suspend fun setExtensionPrefs(store: String, values: Map<String, String?>): Boolean = false
    /** What is at [url]. Given up on as soon as any page's would be, unless the one asking allows more ([Patience]). */
    suspend fun fetch(url: String): String
    /** How far this device's clock is from the server's, in milliseconds; null where it can't be told. */
    suspend fun clockOff(url: String): Long? = null
    /** Where the address led, and what was there. */
    suspend fun follow(url: String): Pair<String, String>
    /** Downloads beside the app's data and returns the file's path. */
    suspend fun download(url: String, name: String): String
    suspend fun delete(path: String)
    suspend fun read(name: String): String?
    suspend fun write(name: String, text: String)
    fun now(): Long
    /** Its own, as "zh-TW". */
    val language: String
    /** The device's clock is a 12-hour one, with AM and PM. */
    val hour12: Boolean get() = false
    /** The device's time zone read again, where the system's own is kept from the app's start: a computer taken abroad with the app open. */
    fun freshZone() {}
    /** Of the day here, 0 to 23. */
    val hour: Int
    /** The system's own click, as a remote's press is heard. */
    fun click() {}
    /**
     * How the device is held, as it moves: [on] is told x (tilted right, -1…1) and y (top towards the person, -1…1); null stops it.
     * For the opening's glass to catch the light as a phone is tilted ([Opening]). Where there is no sensor it never tells.
     */
    fun tilt(on: ((Float, Float) -> Unit)?) {}
    /** How full the battery is, 0 to 100; null where there is none or it can't be told. */
    val battery: Int? get() = null
    /** Tells each time [battery] may have changed, as the system says so, while it is collected. */
    val batteryChanges: kotlinx.coroutines.flow.Flow<Unit> get() = kotlinx.coroutines.flow.emptyFlow()
    /** Shows [icon] ([AppIcon.id], or [CHRISTMAS_ICON]) on the home screen, the Dock or the taskbar; nothing where it can't change. */
    fun showIcon(icon: String) {}
    /** The app's icon can be chosen here ([AppIcon]): not on a TV, whose banner stays. */
    val iconChoice: Boolean get() = false
    /** Christmas's Reindeer stands in for Classic here ([shownIcon]): not on Android, where changing it takes the icon off some home screens. */
    val christmasIcon: Boolean get() = false
    /** As 2026-12-01. */
    fun today(): String
    /** As 2026-12-01-14-30-05: in a file's name, so two made the same day are named apart (a picker that finds the name taken puts " (1)" after .json). */
    fun todayAt(): String = today()
    /** To the system's own home. */
    fun leave() {}
    /** The system's voices, for reading aloud; null where it has none. */
    val voice: Voice? get() = null
    /** Plays music: sound alone, going on out of sight, with the system's controls; null where it can't. Made once. */
    fun audio(): AudioOut? = null
    /** One more of it, for a song that fades in while another ends ([BlendedOut]). */
    fun audioBeside(): AudioOut? = null
    /** [sound] (an .m4a, [name]d for its file) played over and over, silent until it is given a volume; null where it can't be. */
    suspend fun loop(name: String, sound: ByteArray): SoundLoop? = null
    /** Told to Discord where it runs beside the app; null clears it. */
    fun showing(s: Showing?) {}
    /** While a private space is open: no picture of the app in the list of recent apps, nor screenshots of it. */
    fun secure(on: Boolean) {}
    val tellsDiscord: Boolean get() = false
    /**
     * A notification of what is new ([Notifier]): [id] takes the place of one shown before with it, a tap opens the app at the
     * title of [open]'s key (Store.openKey). False where the device shows none.
     */
    fun notify(id: Int, heading: String, text: String, open: String?): Boolean = false
    /** The home screen's widgets ([WidgetShelf]): kept, with their pictures, for them to show while the app is closed. Where there are none, nothing. */
    fun showWidgets(shelf: WidgetShelf) {}
    /** A television whose own home screen takes rows from apps (Android TV's, from Android 8; not Fire TV's). */
    val hasHomeRows: Boolean get() = false
    /** The TV's home screen ([TvShelf]): its Keep watching and Streamlah's own rows made as [shelf] has them, those not in it taken away. */
    fun showHomeRows(shelf: TvShelf) {}
    /** Asks the person to let the app show notifications, where the system asks (Android 13 and on, an iPhone); true if it may. */
    suspend fun allowNotifications(): Boolean = true
    /** The device shows notifications of what is new (not a TV's). */
    val hasNotifications: Boolean get() = false
    /** The app may show notifications here (the person hasn't turned them off in the system's settings). */
    val notifies: Boolean get() = hasNotifications
    /** What is new is looked for while the app is closed too ([Store.lookForNew]): Android's job, an iPhone's background refresh. */
    val checksClosed: Boolean get() = false
    /** Looking for what is new while the app is closed, every [hours] or so (0: not at all). */
    fun checkClosed(hours: Int) {}
    /** Which of a release's files this device takes; null where it can't put one in place itself. */
    fun updateFile(names: List<String>): String? = null
    /** Which of a release's files is put in place by another app (an iPhone's .ipa, by SideStore or AltStore); null where none is. */
    fun sideloadFile(names: List<String>): String? = null
    /**
     * Downloads [r]'s file (only what changed of it, where that can be told) and puts it in this app's place: [told] the bytes
     * come and their whole (-1 where it isn't said) on the way, going on by itself where the connection drops, then [ready]
     * once it is down and being put in place. Null when it is done (the app may close); else what went wrong.
     */
    suspend fun update(r: Release, told: (got: Long, whole: Long) -> Unit, ready: () -> Unit): String? = tr("This device can't update by itself")
    /** How much of [r]'s file would come down here, in bytes; null where that is all of it or can't be told. */
    suspend fun updateTakes(r: Release): Long? = null
    /** The system asks the person before the update is put in place (Android), rather than the app restarting into it. */
    val updateAsks: Boolean get() = false
    /** For testing: where releases are asked of instead of GitHub. */
    val updatesFrom: String? get() = null
    @Composable fun BackHandler(enabled: Boolean, onBack: () -> Unit)
    /** Goes back as the system's own Back does, to the newest [BackHandler]; null where no key of a remote does ([backAtOnce]). */
    @Composable fun goBack(): (() -> Unit)? = null
    /** [bufferMb] 0 is what suits the device. */
    @Composable fun rememberPlayer(bufferMb: Int, software: Boolean): Player
    /**
     * A player readied out of sight (Swipe's first title, on Home): no sound at all, nor the sound taken from another app, until
     * [Player.mute] gives it some; not the one a picture in picture or the volume keys follow until the page playing it leads it.
     */
    @Composable fun rememberQuietPlayer(bufferMb: Int, software: Boolean): Player = rememberPlayer(bufferMb, software)
    /** [p], made by [rememberQuietPlayer] elsewhere, taken up by the page that plays it as [rememberPlayer]'s own would be. */
    @Composable fun rememberGiven(p: Player): Player = androidx.compose.runtime.remember { p }
    /**
     * A quiet player for a few moments of a video beside the page (a title's trailer): it begins without sound, takes the sound
     * from no other app until [Player.mute] gives it some, and isn't the one a picture in picture or the volume keys follow.
     * Null where there is none.
     */
    @Composable fun rememberPreview(): Player? = null
    /** Sizes this device has the room for. */
    val buffers: List<Int>
    /** On mobile data, or a connection that counts it. */
    val metered: Boolean
    /** [metered], as asking ahead goes by ([Store.readyNext]): the iPhone's says it only here. */
    val countsData: Boolean get() = metered
    val hasMobile: Boolean
    /** Other apps here that play videos, by id. */
    suspend fun players(): List<Pair<String, String>>
    /** A small window over other apps, where there is one. */
    val canFloat: Boolean
    fun float()
    /** Out of the small window, where the app makes it itself (a computer's). */
    fun unfloat() {}
    /** The small window moved with the mouse: [start] as the drag begins, then each step of it. */
    fun dragWindow(start: Boolean) {}
    /** Edges and corners the small window is made larger or smaller by, where the system gives it none (Windows). */
    @androidx.compose.runtime.Composable fun SmallWindowEdges(modifier: androidx.compose.ui.Modifier) {}
    /** The app is the small window over others. */
    val floating: Boolean get() = false
    /** The app shares the screen with others (Android's split screen, a pop-up window): one of them touched, this one is still in sight. */
    val besideOthers: Boolean get() = false
    /** The small window goes on with the app itself out of sight. */
    val playsUnseen: Boolean get() = false
    /** The system's page for choosing a file or picture is open over the app (Android): the app left for it isn't the app left. */
    val choosing: Boolean get() = false
    /** What the small window needs to know, while a video is up; null when none is. */
    fun floats(f: Floats?) {}
    /** The system is told of the video that plays ([watching]: its media controls, earbuds' buttons). [watching]'s null: nothing plays. */
    val tellsWatching: Boolean get() = false
    fun watching(w: Watching?, atMs: Long, keys: WatchingKeys) {}
    /** In another player; false when there is none. */
    fun playElsewhere(stream: Stream, subtitles: List<Subtitle>, title: String, atMs: Long, player: String?, onBack: (atMs: Long, ofMs: Long) -> Unit): Boolean
    val hasTouch: Boolean
    /** Pictures kept, in bytes. */
    suspend fun pictureBytes(): Long
    suspend fun clearPictures()
    /** Pictures' files left over that the cache itself doesn't know of, gone ([strays]). */
    suspend fun sweepPictures() {}
    /** The folders where pages read online are kept a while: the app's ([pagePath]) and the manga host's. */
    val pagesDirs: List<String> get() = emptyList()
    /** How it reaches out, as set. */
    fun network(prefs: Prefs)
    val hasDns: Boolean
    /** Whether this network's own DNS (the system's, not Secure DNS) knows [host]: false where it says there is none, null where it can't be told. */
    suspend fun knownHere(host: String): Boolean? = null
    /** [Prefs.proxy] is put to use here. */
    val hasProxy: Boolean get() = false
    /** Runs a Nuvio scraper; its answer as JSON. */
    suspend fun nuvio(polyfill: String, code: String, id: String, settings: String, tmdbKey: String, call: String, timeoutMs: Long): String
    /** Runs one call of a SkyStream plugin ([ScriptRunner.sky]); its answer as JSON. */
    suspend fun sky(setup: List<String>, code: String, call: String, timeoutMs: Long, ask: ScriptAsk? = null): String
    /** A file's bytes, by its whole path; null where it isn't there. */
    suspend fun readBytes(path: String): ByteArray?
    /** The system's own signs, dark on a [light] screen, or not there at all. */
    fun bars(light: Boolean, hidden: Boolean)
    /** Sites that wait for a person. */
    val checks: List<Check>
    suspend fun openCheck(check: Check): Boolean
    /** [url]'s page to the person, as an extension's web view with [agent] would load it, until they close it: its cookies then; null where there is no browser. */
    suspend fun visit(url: String, agent: String?): Map<String, String>? = null
    /** The browser's cookies of [url]'s site gone (a website signed out of). */
    suspend fun forgetSite(url: String) {}
    /**
     * What [url]'s site left in a page the person was shown (the Browser's, for a source: [Store.visitPage]): its check's pass, for the
     * extensions' next requests there, as [visit]'s is; none ([cookies] empty) forgets what was held of it.
     */
    fun passed(url: String, cookies: Map<String, String>, agent: String?) { siteOf(url)?.let { if (cookies.isEmpty()) SitePasses.drop(it) else SitePasses.keep(it, cookies, agent) } }
    /** What an Aidoku source is given (the web, pages taken apart); [keep] told of its settings as they change. Null where none can run. */
    fun aidokuWorld(keep: (Map<String, String>) -> Unit): AidokuWorld? = null
    /** Aidoku's sources run here (their WebAssembly runtime wants Android 8.1 or newer). */
    val runsAidoku: Boolean get() = false
    /** HTML taken apart, as this device does it (Jsoup, Ksoup): what a website's pages are read with. Null where it can't. */
    val dom: AidokuDom? get() = null
    /**
     * A page out of sight where a website's video is looked for ([catchVideos]): [script] put into it and each of its frames as
     * they begin, its videos playing without a press, what it asks for told to its [WebPage.onAsk]. The servers of [lists]
     * ([FilterLists.forVideos]) never asked, as on a website the person browses. Null where there is no browser.
     */
    suspend fun hiddenPage(script: String, lists: Filters? = null): WebPage? = null
    /** A website was opened and may be played next ([WebsiteKeeper.ahead]): what is a program of its own here, slow to start, is started. */
    suspend fun siteAhead() {}
    /** A website shown to the person in StreamLah's own page ([SiteBrowser]); null where there is no browser to show one in. */
    suspend fun siteView(url: String, popups: Boolean): SiteView? = null
    /** YouTube's own player shown in the app ([TubePanel]): whether it can be here. A television's isn't, until a remote is known to work it. */
    val playsTube: Boolean get() = false
    /** It at [url], its player beginning at once; null where there is no browser to show it in. */
    suspend fun tubePlayer(url: String, headers: Map<String, String>): TubePlayer? = null
    /** What to install so that websites open here, where the system lacks it (Linux's WebKitGTK): its command. */
    val siteLacks: String? get() = null
    /** A Yorin extension's page run hidden ([runPage]): its WebViewResult; null where there is no browser. */
    suspend fun runPage(o: kotlinx.serialization.json.JsonObject): kotlinx.serialization.json.JsonObject? = null
    /** It has a browser of its own to show a site's page in ([visit]), as where one signs in. */
    val visits: Boolean get() = canSignIn
    /** A check drawn in StreamLah's own window while the person answers it (a Mac's). */
    val inside: PageInside? get() = null
    /** An extension's own full-screen page (a game) laid over StreamLah's window, where a computer can. */
    val docked: DockedPage? get() = null
    /** The person waits on what the sources find (a video opening), or no longer does: a site's check is shown to them only meanwhile. */
    fun personWaits(on: Boolean) {}
    /**
     * The words on a picture (a manga page), read on this device, [lang] the source's ("ko"): null where it can't read them.
     * Only those of [rows] where given: a long page is read a band at a time ([readBands]).
     */
    suspend fun pageWords(path: String, lang: String?, rows: IntRange? = null): List<PageWords>? = null
    /** The colour around each of [words] on the picture at [path] (a balloon's white, a box's colour), as ARGB: what they are drawn over in. Null where it can't be read. */
    suspend fun pageGrounds(path: String, words: List<PageWords>): List<Int>? = null
    /** Back once pages are read carefully here: at once where they always are; a Mac's Vision readies its careful reading
     *  when the app opens (a minute or so), reading pages quickly and roughly meanwhile, read again after this. */
    suspend fun carefulReading(path: String, lang: String?) {}
    /** The picture at [path] in grey, for vertical writing to be found on it ([verticalColumns]); null where it can't be read. */
    suspend fun pageGrey(path: String): Grey? = null
    /** Words can be read off pictures here: a manga's pages can be translated. */
    val readsPictures: Boolean get() = false
    /** Words in [lang] (a source's, "ar") can be read off pictures here ([pageWords]); else only online ([lensWords]). */
    fun readsWordsIn(lang: String?): Boolean = readsPictures
    /** Rows [top] to [bottom] (exclusive) of the picture at [path] as a JPEG, [most] across at most: a slice sent to Google Lens ([lensWords]); null where it can't be. */
    suspend fun pageJpeg(path: String, top: Int, bottom: Int, most: Int): ByteArray? = null
    /** Posts [body] as it is, bytes rather than text (Google Lens's question); null where this device can't. */
    suspend fun sendBytes(url: String, headers: Map<String, String>, body: ByteArray): Answer? = null
    /** A manga's pages can be read online by Google Lens here ([pageJpeg], [sendBytes]). */
    val readsOnline: Boolean get() = false
    /** Asks, with [body] as JSON where there is one. Any answer is an answer. */
    suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String? = null): Answer
    /** Where asking leads ([send], its redirect not followed nor its answer read): the address its Location names; null where it doesn't lead on. */
    suspend fun leadsTo(url: String, headers: Map<String, String>, body: String?, method: String? = null): String? = null
    /** As [send], posted, waiting as long as two minutes for its answer: a person's own AI, thinking on their own computer. */
    suspend fun sendLong(url: String, headers: Map<String, String>, body: String): Answer = send(url, headers, body, "POST")
    fun socket(url: String, onText: (String) -> Unit, onEnd: (code: Int) -> Unit): Socket
    /** Kept where other apps can't read it. */
    suspend fun secret(name: String): String?
    suspend fun keepSecret(name: String, text: String?)
    /** A fingerprint or face set up on this phone, of which kinds ([Biometric]); null where none is (a TV, a computer, nothing set up). Asked each time: one may be set up while the app is open. */
    fun biometric(): Biometric? = null
    /** The phone's own prompt for the finger or face, titled [title], [back] its way back (Use PIN): true where it was the person's. */
    suspend fun askBiometric(title: String, back: String): Boolean = false
    /** [text] kept as [name] where only a strong finger or face ([Biometric.strong]) gives it back, after the phone's prompt; null forgets it.
     *  The prompt may come as it is kept too (Android's key asks for it to seal). False where it wasn't kept. */
    suspend fun keepBehindBiometric(name: String, text: String?, title: String, back: String): Boolean = false
    /** What [keepBehindBiometric] kept as [name], after the phone's prompt; null where it was cancelled or missed, or nothing is kept (the prompt comes all the same). */
    suspend fun takeBehindBiometric(name: String, title: String, back: String): String? = null
    /** Shows a page to sign in on, until it leads to [back]: that address, or null where the person left it. */
    suspend fun signIn(name: String, url: String, back: String): String?
    val canSignIn: Boolean
    /** This device, as the others list it. */
    val deviceName: String
    /** The files of an archive; none where it isn't one. */
    suspend fun unzip(bytes: ByteArray, /** The most read of each. */ size: Int = 8 shl 20, wanted: (String) -> Boolean = { true }): List<Pair<String, ByteArray>>
    /** Keeps a file for now, and returns its address. */
    suspend fun keep(name: String, bytes: ByteArray): String
    val version: String
    /** What the app has said lately, oldest first. */
    suspend fun logs(): List<String>
    /** A line for the log: what was done with an extension and how it went, so a crash after it says which one. */
    fun note(text: String) {}
    /** All that is kept of it, to save into a file and send: no more than [logs] where nothing more is kept. */
    suspend fun logText(): String = logs().joinToString("\n")
    /** Extensions with something to say (by path) and its words: shown when it is time, as they draw it. */
    val notes: Map<String, String>
    fun showNotes(path: String)
    /** The extension's own card about support, where it can be asked for. */
    suspend fun showSupport(path: String): Boolean
    /** Where the maker of the extension at [path] takes tips; empty for nowhere. */
    suspend fun tip(path: String): String
    /** An extension's own settings were closed. */
    var onSettingsClosed: ((path: String) -> Unit)?
    /** Extensions' own screens, drawn here; null where the system shows them as they are. */
    val own: OwnScreens? get() = null
    /** Where a file is now that was kept by its whole path. */
    fun here(path: String): String = path
    val hasWindow: Boolean
    /** The clock at the top tapped takes the list in sight to its top ([ClockTap]): an iPhone. */
    val clockTaps: Boolean get() = false
    /** Extensions run as on Android itself: their own screens open as they were made, Compose ones too. */
    val androidHost: Boolean get() = false
    /** False where nothing here opens pages. */
    fun openPage(url: String): Boolean
    /** Puts [text] where pasting takes it from; false where there is no such place. */
    fun copy(text: String): Boolean = false
    /** Hands [text] to the device's own way of sending it (a chat app, mail), which the person chooses; false where there is none. */
    fun shareText(text: String): Boolean = false
    /** Pages may be looked inside with a developer's tools (Settings › Browser › Let pages be inspected): this device's own. */
    fun letInspect(on: Boolean) {}
    /** Whether [shareText] can hand anything over here. */
    val sharesText: Boolean get() = false
    /** What pasting would put in, where there is a clipboard and it holds words; null otherwise. */
    fun pasted(): String? = null
    /** Hands a stream's link to an app that downloads (a magnet to a torrent app), which the person chooses; false where there are none. */
    fun downloadElsewhere(stream: Stream, name: String): Boolean = false
    /** Asks for a file of the person's; false when the device has nothing to choose one with. */
    fun pickSubtitle(onPicked: (Subtitle) -> Unit): Boolean
    /** Asks for a text file (a backup, this app's or another's) and gives its text; [onFailed] where the one chosen can't be read or is past [TEXT_FILE_MOST]. False when nothing here chooses files. [Store.pickText] says both.
     *  [place]: it opens in the folder the last one of that name was kept in or chosen from, by [saveFile] too; before there is one, in its [FilePlace.first], else Downloads. An iPhone's picker remembers its folder itself. */
    fun pickText(onFailed: () -> Unit, place: FilePlace? = null, onPicked: (String) -> Unit): Boolean = false
    /** Asks where to keep [text] as a file named [name] (a backup), and keeps it there; [onSaved] once it is, [onFailed] where it can't be; [place] as [pickText]'s. False when nothing here chooses where. */
    fun saveFile(name: String, text: String, onFailed: () -> Unit = {}, place: FilePlace? = null, onSaved: () -> Unit): Boolean = saveFiles(listOf(name to text.encodeToByteArray()), onFailed, place, onSaved)
    /** [files] (each its name and what is in it, as it is) kept where the person chooses, asked once; false where nothing here asks, or not for so many (one alone, but on an iPhone). */
    fun saveFiles(files: List<Pair<String, ByteArray>>, onFailed: () -> Unit = {}, place: FilePlace? = null, onSaved: () -> Unit): Boolean = false
    /** Asks for a video of the person's (on this device, or a share the system's own picker reaches): its name, and an address the player opens. False when nothing here chooses files. */
    fun pickVideo(onPicked: (name: String, url: String) -> Unit): Boolean = false
    /** Asks for a .torrent file of the person's: its name and bytes. False when nothing here chooses files. */
    fun pickTorrent(onPicked: (name: String, bytes: ByteArray) -> Unit): Boolean = false
    /** Asks for a file of another app's (a backup, as Mihon's .tachibk) and gives its bytes; [ends], what its name may end in where the picker filters by it. False when nothing here chooses files. */
    fun pickBytes(ends: Set<String>, onPicked: (bytes: ByteArray) -> Unit): Boolean = false
    /** Files chosen, several at once, whose names end in one of [ends]: copied first where the system lets an app read them only now. False where files can't be chosen. */
    fun pickFiles(ends: Set<String>, onPicked: (List<PickedFile>) -> Unit): Boolean = false
    /** A text file's words, whatever they are written in: UTF-8, else an older Chinese or western file's own. */
    fun textOf(bytes: ByteArray): String = bytes.decodeToString()
    /** Asks for a picture from the person's photos (on a computer, a file): its bytes, a GIF as it is. False when nothing here chooses pictures. */
    fun pickPicture(onPicked: (bytes: ByteArray) -> Unit): Boolean = false
    /** Media servers that answer on this network (Jellyfin, Emby, Plex); none where it can't be asked. */
    suspend fun findServers(): List<FoundServer> = emptyList()
    /** A shared folder (SMB) of a NAS or computer, where this device can read one; null where it can't. */
    fun share(address: String, path: String, user: String, password: String): Folders? = null
    /** Hides the system's own bars while a video plays. */
    fun fullScreen(on: Boolean)
    /** A computer's window, filling the screen or not; and how loud this app is, 0 to 1. */
    val full: Boolean get() = false
    fun toggleFull() {}
    val sound: Float get() = 1f
    /** The phone's volume (0 to 1) as its own buttons set it, where the player shows it itself (an iPhone, whose own box the player's swipe keeps away); null elsewhere. */
    val keyedVolume: Float? get() = null
    /** The mouse's arrow, gone while nothing is to be pointed at. */
    fun pointer(hidden: Boolean): Modifier = Modifier
    /** Turns a phone, until null gives it back. */
    fun turn(way: Way?) {}
    /** Both answer the new level, 0 to 1. */
    fun nudgeVolume(by: Float): Float
    /** The volume can be set from here: not on a TV box whose sound goes out at one level, its TV's own to set. */
    val setsVolume: Boolean get() = true
    /** A door on this network for a phone to show it is on it too (Remote.kt); null where there is no network, or this device is no screen. */
    fun openDoor(answer: suspend (String) -> String?): Door? = null
    /** A door on this device's own network for the person's other devices to take their files through ([Nearby]): at [port] (0: any), several at once; null where it can't be. */
    fun openFilesDoor(port: Int, answer: suspend (String) -> ByteArray?): Door? = null
    /** This device's address on its Wi-Fi or wired network; null where it is on none. */
    fun lanAddress(): String? = null
    /** A key a phone pressed on this TV or computer (Remote.kt), as its own remote or keyboard would. */
    fun press(key: RemoteKey) {}
    fun nudgeBrightness(by: Float): Float
    /** The screen this bright (0 to 1) while it is shown, until null gives it back to the system; false where the app can't set it. */
    fun brightness(level: Float?): Boolean = false
    /** The screen kept from going dark (and the computer from sleeping) until it is let go. */
    fun keepAwake(on: Boolean) {}
    /** Volume keys the app is told of (an Android phone's): they may turn a manga's pages. */
    val volumeKeys: Boolean get() = false
    /** Torrents play here through a server of this device's own (TorrServer). */
    val torrents: Boolean get() = false
    /** That server, started where it isn't running; null where it couldn't be. */
    suspend fun torrentServer(): TorrentServer? = null
    /** Its program, where the app doesn't carry it (Android): downloaded once it is needed. Null: it is in the app, or there is none. */
    val torrentPack: FetchedPart? get() = null
    /** The sounds behind a novel, where the app doesn't carry them (Android). */
    val soundFiles: SoundFiles? get() = null
    /** Whether a stream's server answers with something to play: a few bytes are asked for. */
    suspend fun reach(stream: Stream): Reach
    /** [zoom]: the picture made larger by hand, where it plays. */
    @Composable fun Video(player: Player, modifier: Modifier, zoom: Zoom = Zoom())
    /** Of this device's players, the one the person sees: picture in picture and the sound are its. */
    fun lead(player: Player) {}
    /** The TVs on this Wi-Fi a video can be cast to; null where this device can't cast. */
    val caster: Caster? get() = null
    /** Keeps [stream] in the folder [dir], going on from what is there, and returns the file to play. Throws [SaveError].
     *  A file is named as its source names it, else [name] (the title's). [parts]: how many of a list's pieces are asked for at once ([downloadParts]). */
    suspend fun save(stream: Stream, dir: String, name: String, most: Int, parts: Int, wants: (type: String, language: String) -> Boolean, told: (bytes: Long, total: Long, part: Float) -> Unit): String
    /** How many bytes keeping [stream] at [most]'s height would come to, asked of its server before it is kept with the sounds and subtitles it [wants] (see [keptBytes]); -1 where it can't be told. */
    suspend fun keptSize(stream: Stream, most: Int, wants: (type: String, language: String) -> Boolean): Long = -1
    /** What there is to choose from inside [stream], a list: its heights and its sounds (see [ListInside]); null where it isn't asked here. Throws where its server refuses it. */
    suspend fun listInside(stream: Stream): ListInside? = null
    /** How [stream] comes at [most]'s height, a little of it read (see [paceOf]); null where nothing is in it or it isn't measured here. Throws where its server refuses it. */
    suspend fun pace(stream: Stream, most: Int, bytes: Long = PACE_BYTES): Pace? = null
    /** The first [most] bytes of [stream] at most, to see what is inside it; null where they can't be had (not asked for here). */
    suspend fun streamHead(stream: Stream, most: Int): ByteArray? = null
    /** The first [most] bytes of the file at [path] at most; null where it isn't there. */
    suspend fun fileHead(path: String, most: Int): ByteArray? = null
    /** [use] given the file at [path] to read where it asks (off the main thread); null where it isn't there or can't be read so. */
    suspend fun <T> readingAt(path: String, use: (ReadAt) -> T): T? = null
    /** A subtitle's file; false where it couldn't be had. */
    suspend fun saveText(text: Subtitle, of: Stream, path: String): Boolean
    suspend fun deleteTree(dir: String)
    /** The file at [from] moved to [to] (not over one there): false where it can't be, the file left where it was. */
    suspend fun moveFile(from: String, to: String): Boolean = false
    /** The folder [from] copied whole to [to] (on another drive or card, where [moveFile] can't), [told] the bytes copied so far; false where it can't be (what was begun at [to] taken away). [from] is left as it was. */
    suspend fun copyTree(from: String, to: String, told: (Long) -> Unit): Boolean = false
    /** Takes away the folder [dir] where nothing is left in it. */
    suspend fun deleteIfEmpty(dir: String) {}
    suspend fun treeBytes(dir: String): Long
    fun fileThere(path: String): Boolean
    /** Whether the file [path], which is there, may be read: Android tells of one it won't open (kept before the app was installed again). */
    suspend fun fileOpens(path: String): Boolean = true
    /** Whether the folder [path] is there now (a drive unplugged, a card taken out: not). */
    fun folderThere(path: String): Boolean = true
    fun places(): List<KeepPlace>
    /** Where downloads go while none was chosen: the first of [places], unless the device has a better one (Android's Download folder). */
    fun homePlace(): KeepPlace? = places().firstOrNull()
    /** Asks to write to [place], where that has to be asked (Android before 10, for its Download folder). */
    fun mayKeep(place: KeepPlace) {}
    /** A stream kept as a list of pieces ([path], its index.m3u8) made one file named [name]: that file's path, or null where it can't be. */
    suspend fun joinSaved(path: String, name: String): String? = null
    /** The files in [dir], their paths. */
    suspend fun filesIn(dir: String): List<String> = emptyList()
    /** Every file under [dir], in its folders too, with its size and time: to find downloads a list lost ([Downloads.find]). */
    suspend fun filesUnder(dir: String): List<FoundFile> = emptyList()
    /** Asks to see videos this app didn't put there itself: after it was installed again, Android says the ones before aren't its own. True where it may see them now. */
    suspend fun mayFind(): Boolean = false
    /** Whether [mayFind] would ask: the person hasn't let it yet. */
    val asksToFind: Boolean get() = false
    /** Asks the system to let the person delete [paths], files that are still there though they were deleted: Android lets an app take away only what it put there itself. */
    suspend fun askToDelete(paths: List<String>) {}
    /** The videos already on this device, in their folders; null where they can't be looked for. */
    val deviceFiles: DeviceFiles? get() = null
    /** The music on this device ([OwnSongs]); null where it can't be looked for. */
    val songFiles: SongFiles? get() = null
    /** A computer: files and folders dropped on it are told of, as paths. */
    @Composable fun takesFiles(onDrop: (List<String>) -> Unit): Modifier = Modifier
    /** Folders dropped on it from the computer's own windows, told to [onDrop]. */
    @Composable fun takesFolders(onDrop: (List<String>) -> Unit): Modifier = Modifier
    /** [path] as it is now (an iPhone's folder for the app moves with an update). */
    fun pathNow(path: String): String = path
    /** Where a page's picture read online is kept a while (a Mangayomi source's): [name] in a folder whose oldest go; null where there is none. */
    fun pagePath(name: String): String? = null
    /** Writes [bytes] to the file at [path] (a private space's extension, opened); throws where it can't. */
    suspend fun writeBytes(path: String, bytes: ByteArray): Unit = throw UnsupportedOperationException()
    /** [bytes] at the end of the file at [path], made where there is none. */
    suspend fun appendBytes(path: String, bytes: ByteArray): Unit = throw UnsupportedOperationException()
    /** Where extensions' files are kept; null where it isn't known. */
    val pluginDir: String? get() = null
    /** The whole path of [name] among the app's own files (as [read] and [write] have them), for a file a player is given; null where there is none. */
    fun dataPath(name: String): String? = null
    /** Asks for a folder of the person's own to keep downloads in (a computer's, an Android phone's), which [places] then has (null: it can't be written to, or leave to write there wasn't given); false where none can be chosen. */
    fun pickFolder(onPicked: (KeepPlace?) -> Unit): Boolean = false
    /** Whether [pickFolder] and [showFolder] can be done here: a computer. */
    val canPickFolder: Boolean get() = false
    /** Whether a folder of the person's own can be chosen for downloads ([pickFolder]): a computer's, or an Android phone's, with Android's folder picker. */
    val choosesFolder: Boolean get() = canPickFolder
    /** Whether what [pickFolder] needs is given (Android: All files access); where it isn't, the person is told why before it is asked. */
    val folderAccess: Boolean get() = true
    /** Opens [path] in the system's file manager; false where it can't be. */
    fun showFolder(path: String): Boolean = false
    /** Whether the downloaded file at [path] can be given to another app here ([openElsewhere]). */
    fun opensElsewhere(path: String): Boolean = false
    /** The downloaded file at [path] given to another app to open, the system asking which (VLC, a gallery; on an iPhone its share sheet); false where none can. */
    fun openElsewhere(path: String, name: String): Boolean = false
    /** Whether [showWhere] can show [path] in a file manager here. */
    fun showsWhere(path: String): Boolean = false
    /** The file manager opened at [path], a folder, or at the folder the file [path] is in (chosen in it where that can be); false where it can't. */
    fun showWhere(path: String): Boolean = false
    /** -1 where it can't be told. */
    fun freeBytes(path: String): Long
    /** How much memory the device has in all, in bytes; 0 where it can't be told. */
    val memoryBytes: Long get() = 0L
    /** What runs a translating model here ([Models]); null where nothing can. */
    val deviceAi: DeviceAi? get() = null
    /**
     * A big file from [url] into [path], on from what [path] has already (asked from that byte), up to [total] bytes. [told]
     * hears the bytes there so far and says whether to go on. The bytes there at the end; throws where it can't be fetched.
     */
    suspend fun fetchTo(url: String, path: String, total: Long, told: (Long) -> Boolean): Long = throw UnsupportedOperationException("fetchTo")
    /** The SHA-256 of the file at [path], in hex; null where it can't be read. */
    suspend fun sha256Of(path: String): String? = null
    /** What is being downloaded, so the system lets it go on; null for nothing. */
    fun busy(what: String?, part: Float) {}
    /** What the notification of [busy] offers as Pause (a model's download, which goes on its own); null: none. */
    fun busyPause(pause: (() -> Unit)?) {}
    /** Asks to show its progress, where that has to be asked. */
    fun mayNotify() {}
}

enum class Way { Wide, Tall }

/** [auto]: leaving the app makes the window. [mine]: what plays is theirs to change. */
class Floats(val auto: Boolean, val going: Boolean, val ratio: Float, val mine: Boolean, val onToggle: () -> Unit, val onStep: (Int) -> Unit)

/** Read each from its own scope: position changes must not redraw the title. */
interface Player {
    val positionMs: Long
    val durationMs: Long
    val bufferedMs: Long
    val playing: Boolean
    /** It is to play, though it may be loading. */
    val going: Boolean get() = playing
    /** Where it is this moment, where that is known better. */
    val liveMs: Long get() = positionMs
    /** What it plays has no end, as it says (a live channel, a match as it is played): it plays at 1x, or it runs into its edge and waits. False where this player can't tell. */
    val live: Boolean get() = false
    /** Where a live stream is joined, in what it keeps ([durationMs]): a little before its end, as its newest pieces come. */
    val liveEdgeMs: Long get() = durationMs
    val buffering: Boolean
    val ended: Boolean
    /** Set when the stream can't go on; null again once another opens. */
    val failure: Failure?
    val height: Int
    /** The picture's, once it is known. */
    val shape: Way? get() = null
    /** Its width for each of its height. */
    val ratio: Float get() = 16f / 9f
    /** The stream that is open has shown a picture (or plays sound alone). */
    val showing: Boolean
    /** [software]: the processor decodes. [maxHeight]: 0 for no limit, where a stream offers several sizes. */
    fun open(stream: Stream, subtitles: List<Subtitle>, startMs: Long, software: Boolean, maxHeight: Int, others: List<Stream> = emptyList())
    /** Opened from its start as [open] does, but held paused on its first picture, loading on: the next episode of a short drama, waiting under a swipe. */
    fun ready(stream: Stream, subtitles: List<Subtitle>, software: Boolean, maxHeight: Int, others: List<Stream> = emptyList()) { open(stream, subtitles, 0, software, maxHeight, others); pause() }
    val subtitleTracks: List<Track>
    /** Subtitles whose file wasn't there, by track. */
    val deadSubtitles: Set<String>
    val audioTracks: List<Track>
    /** The sizes one stream offers, where it offers several; [chosenHeight] 0 is by itself. */
    val heights: List<Int>
    val chosenHeight: Int
    val speed: Float
    fun selectSubtitle(id: String?)
    /** [s] added to what plays, and put on where [on], the video going on as it was: false where this player must open it again for that. */
    fun addSubtitle(s: Subtitle, on: Boolean = true): Boolean = false
    fun selectAudio(id: String)
    fun selectHeight(height: Int)
    fun changeSpeed(to: Float)
    /** Later is positive. */
    fun delaySubtitles(ms: Long)
    /** The sound moved against the picture ([SoundTiming]); later is positive. Nothing where this player can't ([delaysSound]). */
    fun delaySound(ms: Long) {}
    val soundDelayMs: Long get() = 0
    val delaysSound: Boolean get() = false
    fun look(prefs: Prefs)
    /** The font file for subtitles where [Prefs.font] is one ([Store.subFont]); null for the three every device has. Before [look]. */
    fun subFont(f: SubFont?) {}
    /** Anime4K's shaders over the picture ([Upscale]), as [Anime4K.load] read them; none while empty. Only where [Platform.upscales]. */
    fun upscale(shaders: List<String>) {}
    /** How much of what [upscale] draws is seen, 0 to 1: the rest is the video as it is. */
    fun upscaleBy(strength: Float) {}
    /** What is drawn over the picture ([look], [upscale]) can be seen as it plays now: ExoPlayer draws nothing over what the processor decodes. */
    val drawsEffects: Boolean get() = true
    /** This player draws them only over what the video chip decodes. */
    val effectsNeedChip: Boolean get() = false
    /** Pictures of this video drawn, and those left out as they came too late, counted since it began; null where a player doesn't tell. */
    fun framesDrawn(): Pair<Int, Int>? = null
    /** The look and its dials while one is moved: drawn at once, before they are saved and [look] says them. */
    fun tune(e: VideoEffects) {}
    /** What [upscale] gives can be drawn here: false once the graphics chip has refused it. */
    val canUpscale: Boolean get() = true
    /** Before and after side by side: left of the line the video as it is, without upscaling, look or dials. Null: no line. */
    fun compare(at: Compare?) {}
    fun toggle()
    fun pause()
    /** Plays, whatever it was: one taken over ([CastAware.takeOver]) is told so, not toggled on what may be an old word of its state. */
    fun play() { if (!going) toggle() }
    fun seekTo(ms: Long)
    /** To this very place, where [seekTo] may go to the nearest one that shows at once. */
    fun seekExactly(ms: Long) = seekTo(ms)
    /** The picture shown now, read as small as a glow needs ([GLANCE_W] by [GLANCE_H] colours, 0xRRGGBB), without the player's black bars; null where it can't be read (protected, or none yet). */
    suspend fun glance(): IntArray? = null
    /** What its start was spent on, for the log ([Store.tellStart]); said once. */
    fun startNote(): String? = null
    /** It draws its own black bars on a surface nothing beneath shows through: made the video's own shape, it has none. */
    val ownBars: Boolean get() = false
    /** Without sound, or with it again. */
    fun mute(on: Boolean) {}
    /**
     * The person's own Mute (the bar's, issue 36): silent while it plays on as it was, its sound track kept, apart from [mute] (a player
     * aside readied quietly). mpv's sound switch, not its track: a live channel's track put on again after a while froze it, silent.
     */
    fun hush(on: Boolean) = mute(on)
    /** What plays and how, for Stream info; null where this player can't tell. */
    suspend fun facts(): Facts? = null
    /** Its sound heard by [ear] as it plays (subtitles timed by speech); null to stop. False where this player can't share it. */
    fun listen(ear: Ear?): Boolean = false
    /**
     * The sound from [fromMs] to [toMs] of what is open, read faster than it plays (by a quiet player of its own) into [ear];
     * false where it can't be. Cancelled, it stops.
     */
    suspend fun hearAhead(fromMs: Long, toMs: Long, ear: Ear): Boolean = false
    /** The subtitle shown, as its file's text: where it is one of those given with the stream, or added; null for one inside the stream. */
    suspend fun subtitleFile(): String? = null
    /** The subtitle shown is one inside the stream, of words (not pictures), that [readAhead] can read: else false. */
    suspend fun readsInside(): Boolean = false
    /**
     * The lines of the subtitle shown (one inside the stream) from [fromMs] to [toMs], read faster than it plays by a quiet player
     * of its own: null where they can't be. Cancelled, it stops.
     */
    suspend fun readAhead(fromMs: Long, toMs: Long): List<Cue>? = null
    /** The subtitle chosen kept on but not shown ([hidden]), its lines read by [shownLine], or shown again. */
    fun hideSubtitles(hidden: Boolean) {}
    /** The line of the subtitle chosen at this moment, shown or [hidden][hideSubtitles], with when it starts and ends; null for none. */
    suspend fun shownLine(): Cue? = null
    /** [t], one of [subtitleTracks] inside the stream, can be Subtitle 2 here ([selectSecond]): a player that keeps two on at once (mpv's). */
    fun canBeSecond(t: Track): Boolean = false
    /** A track inside the stream kept on as Subtitle 2, unshown, its lines read by [secondLine]; null for none. */
    fun selectSecond(id: String?) {}
    /** The line of Subtitle 2 ([selectSecond]) at this moment, with when it starts and ends; null for none. */
    suspend fun secondLine(): Cue? = null
    fun release()
}

/** What a player says of what it plays: 0 and null where it doesn't know. [bitrate] in bits a second. */
class Facts(
    val engine: String, val decoder: String? = null, val software: Boolean = false,
    val codec: String? = null, val width: Int = 0, val height: Int = 0, val bitrate: Long = 0, val fps: Float = 0f,
    /** HDR10, HLG, Dolby Vision (and its profile); null for SDR. */ val hdr: String? = null,
    val audioCodec: String? = null, val channels: Int = 0, val sampleRate: Int = 0,
    /** The HDR this screen shows, as the system says; null where it isn't asked. */ val display: List<String>? = null,
    /** From opening to the first picture. */ val firstFrameMs: Long = 0,
    /** Times it stopped to wait once it had begun. */ val rebuffers: Int = 0,
)

expect fun Image.asSoftwareBitmap(): ImageBitmap
/** Moved to the GPU here, off the drawing thread. */
expect fun ImageBitmap.uploaded(): ImageBitmap
expect fun ImageRequest.Builder.software(): ImageRequest.Builder
expect fun ImageRequest.Builder.lean(): ImageRequest.Builder

expect fun pictureShader(bitmap: ImageBitmap, matrix: androidx.compose.ui.graphics.Matrix): androidx.compose.ui.graphics.Shader

object Probe {
    var bits = 0; fun on(b: Int) = bits and b != 0
}

/** Why something couldn't be kept, in words. [stale]: its links may only have aged. */
class SaveError(message: String, val stale: Boolean = false, /** There is no room. */ val full: Boolean = false, /** What the server answered, where it refused. */ val code: Int = 0) : Exception(message)

/** [Platform.openDoor]'s: where it is (host:port), until it is closed. */
interface Door { val address: String; /** Still open: iOS closes a sleeping app's. */ val alive: Boolean get() = true; fun close() }

/**
 * How long [Platform.fetch] waits for a server that says nothing yet: `withContext(Patience(ms)) { platform.fetch(url) }`. Without
 * it a server silent for 10 s is given up on (OkHttp's own limit, on Android and computers; 30 s on iPhone).
 */
class Patience(val ms: Long) : kotlin.coroutines.AbstractCoroutineContextElement(Patience) { companion object Key : kotlin.coroutines.CoroutineContext.Key<Patience> }

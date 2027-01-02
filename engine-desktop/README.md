The CloudStream engine of Mac, Windows, Linux and iPhone: Streamlah's own, as `../engine-android` is Android's.

`engine/` is its source, a Gradle build of its own (Kotlin 2.4.0, Java 11 bytecode, as the iPhone's OpenJDK runs it):
android-stubs (Android's classes as extensions use them), app-shims (CloudStream's app classes they call), engine-core
(the JSON protocol, the extensions and their results), engine-jvm (DEX to Java classes, the host on computers and
iPhone), framework-gen (fills the stand-ins and indexes the rest of Android at build time) and ui-core (extensions'
screens as a tree). It came from SkyStream Dev's `packages/cs3_engine/engine` (GPL-3.0) at `7f22fcc`, the same as its
public tag `v2.9.0-dev.20261201`, and is no longer taken from there.

`tools/engine.sh` builds it with this repo's Gradle and puts the jars in `lib/` (only those that changed): its own,
the filled stand-ins and every library it runs with. Needs Android's android.jar for API 36 (ANDROID_HOME or
~/Library/Android/sdk), which framework-gen reads. `lib/` is committed: shared's EngineLoader.kt starts it on computers,
tools/iphone.sh copies it for iPhone, the installers carry it. Its tests: `./gradlew -p engine-desktop/engine test`.
CloudStream's `library` comes from `../engine-android/m2` (tools/cloudstream-library.sh).
Its M3u8Helper is patched (0002): a size whose sound is a playlist of its own isn't given by itself, the master playlist is.

What Streamlah changed in SkyStream's (once patches, now in the code):
- Engine.kt: loadLinks asked with `tell` tells each link and subtitle as it is found (`linkFound`), so a list to choose
  from fills while a source that looks in many places goes on (the same is in engine-android); `relay`, the address
  where a link is had with what its source does to requests (VideoRelay.kt, Streamlah's); each provider known by the name
  it loaded with, as some rename themselves after (GramFlix); `prefs` and `setPrefs`,
  extensions' settings read and set while it runs, as engine-android's (sync: DesktopPlatform and IosPlatform's
  setExtensionPrefs, then reloadPlugin).
- VideoRelay.kt: a piece whose server says no length goes on in chunks, so mpv knows where it ends (Kisskh's donghua).
- Dex2Jar.kt, Plugin.kt: extensions built against today's CloudStream (Phisher's StreamPlay and others) load: the
  `$stable` number Compose gives each class is read as 0; a method too big to convert is stood in for, not its whole class.
  Methods share the heap by what taking them out of SSA will need, so the small ones beside a giant convert.
  A whole class the full heap had no room for is converted again once the rest are done, and a conversion kept without
  some is done again (three times at most): an extension short of one doesn't load.
- Dex2Jar.kt, KeptServerSocket.java: a server an extension opens on the device (Eclipsia's streams come through its own)
  takes its port again when an iPhone took the socket from the sleeping app, which had left all its links dead till the
  app was started again. Conversions made before are carried over with it (CACHE_VERSION 7).
- Behind.kt, Engine.kt, PluginClassLoader.kt: `behind`, what an address of an extension's own server stands for (the address
  out there and its headers, read from the extension's map), so a link last played with still plays once the app was closed.
- engine-jvm's `ir` (OutOfSsa, Registers, CopiesGone, LiveLocals): dex2jar's three slowest steps (its UnSSATransformer,
  Ir2JRegAssignTransformer and RemoveLocalFromSSA, 2.4.38, Apache-2.0) written anew with the same results, on bits instead
  of an object for every local at every statement. MovieFox (12.6 MB of code, with StreamPlay and StreamHubOne inside) took
  53 to 72 s the first time on a Mac and 3 to 4 minutes of its processors; now 11 s and 42 s. The giants (invokeMovieBox,
  2 GB before) fit in any heap; one over a class file's 64 KB is stood in for, as with it its whole class was refused
  (StreamPlay 778). FasterStepsTest holds them to dex2jar's own: `CS3=<a .cs3 or a folder>` on others.
- Dex2Jar.kt (`open`, `AsNeeded`), PluginClassLoader.kt: an extension that isn't converted yet loads at once, each class
  converted as it is first needed, on threads of their own; the rest follows on one thread of the lowest priority once
  nothing is waited for, and is kept as a whole conversion is. MovieFox brings 21 extensions of its own and opens them all
  as it loads. AsNeededTest holds the classes to a whole conversion's (CS3=<a folder of .cs3> for others than the fixture).
- Dex2Jar.kt, Engine.kt: `convertPlugin{path}` converts an extension ahead of its loadPlugin on one thread of the lowest
  priority, then rests as long (3 s at most): the app asks it for updates nobody waits for (Store.fetchPlugin), which took a Windows computer's processor to
  70% and more with 200 extensions. The first use, an install and an update by hand convert at full speed, as before.
- Engine.kt (as engine-android's): Home's rows can be asked at once, but one by one for an extension that wants them so
  (`sequentialMainPage`), as CloudStream does; the app asks four at a time.
- Engine.kt (as engine-android's): a Home has a minute, or as long as its extension says (getMainPageTimeoutMs, two minutes
  at most), not 30 s: NetMirror looks its titles' names up for 30 s at most first, and all it had found was lost.
- ActivityManager.java: the device's memory is the computer's, not this engine's heap, which made StreamPlay take a
  computer for a weak phone and ask 8 sites at once rather than 40; OwnPicks.kt has it pick anew where it had kept that.
  iPhone's Java can't tell its memory: the heap still, there.
- Engine.kt (as engine-android's): a loadLinks that has found some goes on up to two minutes (LINKS_LIMIT_MS), not
  30 s, as sources that ask many sites give each its own time (MovieFox: 15 to 45 s a server); `stopLinks{tell}` ends
  one the app no longer waits on.
- ExtensionUi.kt, Popups.kt, ExtensionUiHost.kt, JvmUiHost.kt, Engine.kt (as engine-android's): a site's check that an extension shows
  a window for while Home loads (`mainPage` with `by: "home"`) is held for the person (`checkHeld`, `openCheck`, `leaveCheck`), not closed unseen.
- RemoteWebViewHost.kt, ClearanceInterceptor.kt, Engine.kt (as engine-android's): a check or page the app is asked for is
  taken back (`webRequest` with `cancel`) once the extension's request is cancelled or out of time, and a page's own time
  begins as it opens (`webStarted`), after 60 s at most in the app's line for its few hidden pages (PageRoom.kt).
- dalvik.system's BaseDexClassLoader, DexClassLoader, InMemoryDexClassLoader and PathClassLoader (DexLoading.java,
  JvmPluginLoader): code an extension loads itself is converted as a .cs3 is, under the loader it names (MovieFox
  carries StreamPlay and StreamHubOne so); DEX given in memory is kept by its contents in `dex-loaded`.
- JvmUiHost.kt: Back that a window takes itself (a Compose screen's BackHandler, a step back within it) leaves the window open.
- UiTree.kt, UiActions.kt: a switch an extension draws itself (a tapped frame with a track and a knob, StreamHubOne's)
  is read and set as a switch, as is one view of its own class that says whether it is checked (`isChecked` or
  `getChecked`, Eclipsia's ToggleView). A FrameLayout's children read from top to bottom: those it pins to its top
  first, to its bottom last (Eclipsia's header and Save bar, laid over its pages).
- JvmPages.kt, WebView.java: a web view no window holds (an extension's own hidden browser, ArrowTV's) gets a page of
  the app's, out of sight (`page` with `hidden`), whose requests reach its shouldInterceptRequest; while it is open the
  call's clock stands still, as for WebViewResolver, and the app closes it after 90 s (Browsing.kt). One in a window
  that isn't on screen still loads nothing.
- android.graphics (Bitmap, BitmapFactory, Canvas, Paint, Typeface, Shader and its gradients, Matrix, Path, Rect,
  RectF), Uri.fromFile: an extension draws its own pictures (Eclipsia's LiveSports its posters, saved as JPEG and
  given as file:// addresses, put together in memory). Pixels are an int[] of the Bitmap's; Java2D.java, the only class naming java.awt,
  draws, measures text (an extension's own font files), reads (WebP by TwelveMonkeys', as engine-manga-jvm) and
  saves them. An iPhone's Java has no java.awt: there drawing fails as a LinkageError the callers catch, measuring
  gives 0, and the rest loads.
- WebCookies.java: `Max-Age=0` (or less) takes a cookie away, as Android's store does; it was kept as an empty one
  (BatCave's guard clears its cookie so, then took the empty one for a pass).
- DataStore.kt (as engine-android's): `setKey` keeps a string as JSON, in quotes, as CloudStream's app does
  (`toJsonLiteral`): the `getKey` compiled into extensions reads JSON, and read a bare one as nothing (CineStream's
  GramCinema token, issue 24). The engine, as it starts, puts in quotes the strings kept bare before; `setPrefs` too, for
  those that come from a device that kept them so.
- WebView.java, org/chromium/support_lib_glue: `getWebViewClassLoader()` finds a Chromium support library whose factory
  says it has none of its features, as an old web view's: androidx.webkit (and keiyoushi's copy of it) keeps to plain
  web view calls instead of failing on a null provider.

Beside it, Streamlah's own: extensions' screens made with Compose (StreamPlay's, Cinemacity's) need nothing of
SkyStream's: ../engine-compose stands in for Android's Compose classes they name and runs them on the app's own Compose,
out of sight, read as the engine's views (`./gradlew :engine-compose:intoEngine` puts it and material3 in lib/compose).
An iPhone's Java has none of the graphics that needs (Skia, AWT): there ../engine-compose-light runs them, Compose's own runtime
and value classes with Streamlah's own stand-ins for the controls, which draw nothing and only say what they are
(`./gradlew :engine-compose-light:intoEngine` puts it and those into lib/compose-light, which tools/iphone.sh puts beside the
engine's jars). They have what extensions call, read out of over 1,000 public extensions by tools/compose-calls.py (34 have such a
screen): a call that is new fails its screen, so make the list again now and then, and `:engine-compose-light:test` names what is missing.
Manga: ../engine-manga-jvm (`./gradlew :engine-manga-jvm:intoEngine`: lib/manga and lib/manga-entry.jar). Its own
kotlinx.coroutines has a Main dispatcher of its own (the engine's main thread), and its loader lists only its own
coroutines services: the engine's are for the engine's copy, and left the host with none.
STREAMLAH_SEMANTICS=1 writes what Compose tells of each screen to the engine's log.
- WayOut.kt: a plain socket isn't sent through an extension's proxy (ByeDPI's), as on Android. A computer's Java asks the
  process's chooser for each socket too, so the proxy's own way to a site led back into itself, and every request failed
  ("SOCKS: Connection refused").

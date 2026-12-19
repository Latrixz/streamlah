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

What Streamlah changed in SkyStream's (once patches, now in the code):
- Engine.kt: loadLinks asked with `tell` tells each link and subtitle as it is found (`linkFound`), so a list to choose
  from fills while a source that looks in many places goes on (the same is in engine-android); `relay`, the address
  where a link is had with what its source does to requests (VideoRelay.kt, Streamlah's); each provider known by the name
  it loaded with, as some rename themselves after (GramFlix); `prefs` and `setPrefs`,
  extensions' settings read and set while it runs, as engine-android's (sync: DesktopPlatform and IosPlatform's
  setExtensionPrefs, then reloadPlugin).
- Dex2Jar.kt, Plugin.kt: extensions built against today's CloudStream (Phisher's StreamPlay and others) load: the
  `$stable` number Compose gives each class is read as 0; a method too big to convert is stood in for, not its whole class.
  Methods share the heap by what taking them out of SSA will need (frames of every local at every statement), so a giant
  one (StreamPlay's invokeMovieBox, about 2 GB) is stood in for at once and the small ones beside it (loadFresh) convert.
- Engine.kt (as engine-android's): a loadLinks that has found some goes on up to two minutes (LINKS_LIMIT_MS), not
  30 s, as sources that ask many sites give each its own time (MovieFox: 15 to 45 s a server); `stopLinks{tell}` ends
  one the app no longer waits on.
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
  given as file:// addresses). Pixels are an int[] of the Bitmap's; Java2D.java, the only class naming java.awt,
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
Manga: ../engine-manga-jvm (`./gradlew :engine-manga-jvm:intoEngine`: lib/manga and lib/manga-entry.jar). Its own
kotlinx.coroutines has a Main dispatcher of its own (the engine's main thread), and its loader lists only its own
coroutines services: the engine's are for the engine's copy, and left the host with none.
STREAMLAH_SEMANTICS=1 writes what Compose tells of each screen to the engine's log.

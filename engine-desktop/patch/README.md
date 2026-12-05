The desktop engine is SkyStream's (packages/cs3_engine/engine) with these on top: copy it, apply Engine.kt.patch, Dex2Jar.kt.patch, Plugin.kt.patch, UiTree.kt.patch and JvmUiHost.kt.patch (patch -p0 in the copy), add VideoRelay.kt beside Engine.kt, ./gradlew :engine-jvm:jar :engine-core:jar :app-shims:jar :ui-core:jar, and take the jars to ../lib.

Engine.kt.patch, among the rest: loadLinks asked with `tell` tells each link and subtitle as it is found (`linkFound`), so a list to choose from fills while a source that looks in many places goes on (the same is in ../../engine-android).

JvmUiHost.kt.patch: Back that a window takes itself (a Compose screen's BackHandler, a step back within it) leaves the window open.

UiTree.kt.patch: a switch an extension draws itself (a tapped frame with a track and a knob, StreamHubOne's) is read and set as a switch.

Extensions' screens made with Compose (StreamPlay's, Cinemacity's) need nothing of SkyStream's: ../../engine-compose stands in for Android's Compose classes they name and runs them on the app's own Compose, out of sight, read as the engine's views (`./gradlew :engine-compose:intoEngine` puts it and material3 in ../lib/compose). The engine is started with them by shared's EngineLoader.kt. STREAMLAH_SEMANTICS=1 writes what Compose tells of each screen to the engine's log.

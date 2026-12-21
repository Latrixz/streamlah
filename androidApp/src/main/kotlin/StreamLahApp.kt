package com.streamlah.app

import com.streamlah.AndroidCrashes

/**
 * The app's Application: extensions' (ExtensionHostApplication), with an error nothing caught kept from the very start of the
 * process, before the app's screen or anything of CloudStream's has run (see AndroidCrashes, StartTrouble).
 */
class StreamLahApp : dev.akash.cs3engine.android.ExtensionHostApplication() {
    override fun onCreate() {
        AndroidCrashes.watch(this, runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull().orEmpty())
        // StreamLah Test watches the whole time it is shown (AndroidCrashes.watchOpen): a TV box that restarted while it was used.
        AndroidCrashes.watchOpen = packageName.endsWith(".test")
        AndroidCrashes.where = { com.streamlah.NavHolder.nav?.let { n -> n.tab.name + n.stack.lastOrNull()?.let { " > " + ((it as? com.streamlah.Screen.Setting)?.page?.name ?: it.javaClass.name.removePrefix("com.streamlah.")) }.orEmpty() } }
        // The home screen's widgets drawn again as what they show changes (Widgets.kt).
        com.streamlah.HomeWidgets.changed = { ContinueWidget.all(it) }
        com.streamlah.HomeWidgets.musicChanged = { MusicWidget.all(it) }
        super.onCreate()
    }
    override fun onTrimMemory(level: Int) { AndroidCrashes.trimmed(level); super.onTrimMemory(level) }
}

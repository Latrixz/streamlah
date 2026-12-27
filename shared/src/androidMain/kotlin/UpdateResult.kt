package com.streamlah

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller

/** Android's answer to an update: mostly "ask first", which opens its own install screen. */
class UpdateResult : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE) != PackageInstaller.STATUS_PENDING_USER_ACTION) InstallWait.over(context)
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION") val ask = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                context.startActivity(ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            PackageInstaller.STATUS_SUCCESS -> {}
            else -> {
                val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
                android.util.Log.w("StreamLah", "update: ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
                // Refused with the compiled-code profile beside it: never sent again, and the update installed without it.
                // Not when the app was installed again over itself to be compiled: without the profile that would be for nothing.
                if (intent.getBooleanExtra(WITH_PROFILE, false) && !intent.getBooleanExtra(AGAIN, false) && (status == PackageInstaller.STATUS_FAILURE || status == PackageInstaller.STATUS_FAILURE_INVALID)) {
                    runCatching { noProfile(context).createNewFile() }
                    runCatching { updateApk(context).takeIf { it.isFile }?.let { installUpdate(context, it, profile = false) } }
                }
            }
        }
    }
}

/** Once Android has put the new version in place: back into it, or where the system won't allow that, a note to tap. */
class Updated : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        InstallWait.over(context)
        runCatching { updateApk(context).let { it.delete(); java.io.File(it.parentFile, "update.from").delete() }; updatePart(context).let { it.delete(); java.io.File(it.path + ".from").delete() } }
        val open = context.packageManager.getLaunchIntentForPackage(context.packageName)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) ?: return
        runCatching { context.startActivity(open) }
        runCatching {
            val m = context.getSystemService(android.app.NotificationManager::class.java)
            if (android.os.Build.VERSION.SDK_INT >= 26) m.createNotificationChannel(android.app.NotificationChannel("updates", "Updates", android.app.NotificationManager.IMPORTANCE_DEFAULT))
            val tap = android.app.PendingIntent.getActivity(context, 0, open, android.app.PendingIntent.FLAG_IMMUTABLE)
            val b = if (android.os.Build.VERSION.SDK_INT >= 26) android.app.Notification.Builder(context, "updates") else @Suppress("DEPRECATION") android.app.Notification.Builder(context)
            m.notify(8, b.setSmallIcon(android.R.drawable.stat_sys_download_done).setContentTitle("Streamlah $APP_VERSION").setContentText(updatedNote()).setContentIntent(tap).setAutoCancel(true).build())
        }
    }
}

private const val WITH_PROFILE = "withProfile"
private const val AGAIN = "again"
/** This device refused an update with its profile beside it once: never sent again. */
internal fun profileRefused(context: Context) = noProfile(context).exists()
private fun noProfile(context: Context) = java.io.File(context.noBackupFilesDir, "update.noprofile")

/**
 * The update handed to Android's installer, with its baseline profile beside it (a .dm, as Google Play sends one): Android
 * compiles the app's busy code as it installs it. Without one an update ran in Android's interpreter until the device had lain
 * idle long enough for it to be compiled, which a TV switched off at the wall may never do: a projector's Settings drew a frame
 * in 0.7 s to 3.7 s after 1.0, and in 30 ms with it.
 */
internal fun installUpdate(context: Context, apk: java.io.File, profile: Boolean, again: Boolean = false) {
    val installer = context.packageManager.packageInstaller
    val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
        setAppPackageName(context.packageName)
        if (android.os.Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
    }
    // Android 9 reads a .dm given with an APK; the profile is the APK's own, made for its code.
    val dm = if (profile && android.os.Build.VERSION.SDK_INT >= 28 && !noProfile(context).exists()) runCatching { dexMetadata(context, apk) }.getOrNull() else null
    val id = installer.createSession(params)
    installer.openSession(id).use { session ->
        session.openWrite("streamlah.apk", 0, apk.length()).use { out -> apk.inputStream().use { it.copyTo(out) }; session.fsync(out) }
        // Named as the APK is: that is how Android pairs them.
        if (dm != null) session.openWrite("streamlah.dm", 0, dm.size.toLong()).use { out -> out.write(dm); session.fsync(out) }
        val flags = android.app.PendingIntent.FLAG_UPDATE_CURRENT or (if (android.os.Build.VERSION.SDK_INT >= 31) android.app.PendingIntent.FLAG_MUTABLE else 0)
        val result = Intent(context, UpdateResult::class.java).putExtra(WITH_PROFILE, dm != null).putExtra(AGAIN, again)
        InstallWait.begun(context, id)
        session.commit(android.app.PendingIntent.getBroadcast(context, id, result, flags).intentSender)
    }
}

/**
 * A .dm: the APK's baseline profile (assets/dexopt) as primary.prof, in this Android's own form, and its metadata as
 * primary.profm. The APK carries it in Android 9's form (010); Android 12 and later read only theirs (015), and given the
 * other one, a projector on Android 14 installed the update without compiling it ("verify"). Put in this device's form by
 * the library that does it for the app at its first start (ProfileInstaller), read from the downloaded APK.
 */
@android.annotation.SuppressLint("RestrictedApi")
internal fun dexMetadata(context: Context, apk: java.io.File): ByteArray? {
    val info = context.packageManager.getPackageArchiveInfo(apk.path, 0)?.applicationInfo ?: return null
    info.sourceDir = apk.path; info.publicSourceDir = apk.path
    val assets = context.packageManager.getResourcesForApplication(info).assets
    val made = java.io.File(context.noBackupFilesDir, "update.prof").apply { delete() }
    val quiet = object : androidx.profileinstaller.ProfileInstaller.DiagnosticsCallback {
        override fun onDiagnosticReceived(code: Int, data: Any?) {}
        override fun onResultReceived(code: Int, data: Any?) {}
    }
    // Named as Android names the APK it installs, as the library names the app's own.
    val writer = androidx.profileinstaller.DeviceProfileWriter(assets, Runnable::run, quiet, "base.apk", "dexopt/baseline.prof", "dexopt/baseline.profm", made)
    if (!writer.deviceAllowsProfileInstallerAotWrites()) return null
    if (!writer.read().transcodeIfNeeded().write()) return null
    val prof = made.readBytes().also { made.delete() }.takeIf { it.isNotEmpty() } ?: return null
    val meta = java.util.zip.ZipFile(apk).use { zip -> zip.getEntry("assets/dexopt/baseline.profm")?.let { e -> zip.getInputStream(e).use { it.readBytes() } } }
    val out = java.io.ByteArrayOutputStream()
    java.util.zip.ZipOutputStream(out).use { z ->
        listOfNotNull("primary.prof" to prof, meta?.let { "primary.profm" to it }).forEach { (name, bytes) ->
            // Stored, not compressed, as the tools write them.
            val crc = java.util.zip.CRC32().apply { update(bytes) }
            z.putNextEntry(java.util.zip.ZipEntry(name).apply { method = java.util.zip.ZipEntry.STORED; size = bytes.size.toLong(); compressedSize = bytes.size.toLong(); this.crc = crc.value })
            z.write(bytes); z.closeEntry()
        }
    }
    return out.toByteArray()
}

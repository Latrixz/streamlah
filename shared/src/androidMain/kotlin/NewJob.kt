package com.streamlah

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * What is new looked for while the app is closed ([Store.lookForNew]), every few hours as Android lets it: with a network, not
 * on a low battery. The app's data is opened as the app would open it (Shared.store), with no window; what it finds is said by
 * notifications ([AndroidNotes]). Android's JobScheduler, as WorkManager isn't one of the app's libraries.
 */
class NewJob : JobService() {
    private var job: Job? = null
    override fun onStartJob(params: JobParameters): Boolean {
        val store = runCatching { Shared.store(applicationContext) }.getOrNull() ?: return false
        job = CoroutineScope(Dispatchers.Main).launch {
            try {
                withTimeoutOrNull(9 * 60_000L) {
                    while (!store.ready) delay(250)
                    store.lookForNew()
                    // What was found written down before Android may end the process.
                    delay(3_000)
                }
            } finally { jobFinished(params, false) }
        }
        return true
    }
    override fun onStopJob(params: JobParameters): Boolean { job?.cancel(); return true }

    companion object {
        private const val ID = 4711
        /** Every [hours] (0: none), kept over a restart. */
        fun every(context: Context, hours: Int) = runCatching {
            val js = context.getSystemService(JobScheduler::class.java) ?: return@runCatching
            if (hours <= 0) { js.cancel(ID); return@runCatching }
            val ms = hours * 3_600_000L
            val was = if (Build.VERSION.SDK_INT >= 24) js.getPendingJob(ID) else js.allPendingJobs.firstOrNull { it.id == ID }
            if (was != null && was.intervalMillis == ms) return@runCatching
            js.schedule(JobInfo.Builder(ID, ComponentName(context, NewJob::class.java)).setPeriodic(ms)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true)
                .apply { if (Build.VERSION.SDK_INT >= 26) setRequiresBatteryNotLow(true) }.build())
        }
    }
}

/** Notifications of what is new: a channel of their own, a tap opening the app at the title ([OPEN]). */
internal object AndroidNotes {
    const val OPEN = "com.streamlah.open"
    private const val CHANNEL = "new"
    fun show(context: Context, id: Int, heading: String, text: String, open: String?): Boolean = runCatching {
        val m = context.getSystemService(NotificationManager::class.java)
        if (!m.areNotificationsEnabled()) return false
        if (Build.VERSION.SDK_INT >= 26) m.createNotificationChannel(NotificationChannel(CHANNEL, tr("New episodes and chapters"), NotificationManager.IMPORTANCE_DEFAULT))
        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)?.apply {
            if (open != null) putExtra(OPEN, open)
            addFlags(android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val icon = context.resources.getIdentifier("ic_note", "drawable", context.packageName).takeIf { it != 0 } ?: android.R.drawable.stat_notify_more
        @Suppress("DEPRECATION") val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(context, CHANNEL) else Notification.Builder(context)
        m.notify(id, b.setSmallIcon(icon).setContentTitle(heading).setContentText(text).setStyle(Notification.BigTextStyle().bigText(text)).setAutoCancel(true)
            .setColor(0xFF2FB67C.toInt()).setCategory(Notification.CATEGORY_RECOMMENDATION)
            .apply { if (launch != null) setContentIntent(PendingIntent.getActivity(context, id, launch, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)) }.build())
        true
    }.getOrDefault(false)
    fun allowed(context: Context) = runCatching { context.getSystemService(NotificationManager::class.java).areNotificationsEnabled() }.getOrDefault(false)
}

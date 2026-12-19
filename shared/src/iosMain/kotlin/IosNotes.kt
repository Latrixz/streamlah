package com.streamlah

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.BackgroundTasks.BGAppRefreshTaskRequest
import platform.BackgroundTasks.BGTaskScheduler
import platform.Foundation.NSDate
import platform.Foundation.dateWithTimeIntervalSinceNow
import platform.UserNotifications.*
import kotlin.coroutines.resume

/**
 * An iPhone's notifications of what is new ([Notifier]): local ones, which need no push service. What is new is looked for while
 * the app is closed by iOS's background refresh (BGAppRefreshTask [TASK], registered and run in main.swift through
 * Shared.lookForNew), as often as iOS lets it: [every] is when it may first come, not when it will.
 */
object IosNotes {
    const val TASK = "com.streamlah.app.new"
    /** The system lets the app show them, as last asked. */
    var allowed = false; private set

    fun refresh() {
        UNUserNotificationCenter.currentNotificationCenter().getNotificationSettingsWithCompletionHandler { s ->
            allowed = s?.authorizationStatus == UNAuthorizationStatusAuthorized || s?.authorizationStatus == UNAuthorizationStatusProvisional
        }
    }

    suspend fun ask(): Boolean = suspendCancellableCoroutine { c ->
        UNUserNotificationCenter.currentNotificationCenter().requestAuthorizationWithOptions(UNAuthorizationOptionAlert or UNAuthorizationOptionSound or UNAuthorizationOptionBadge) { ok, _ ->
            allowed = ok
            if (c.isActive) c.resume(ok)
        }
    }

    fun show(id: Int, heading: String, text: String, open: String?): Boolean {
        val content = UNMutableNotificationContent().apply {
            setTitle(heading); setBody(text); setSound(UNNotificationSound.defaultSound)
            if (open != null) setUserInfo(mapOf<Any?, Any?>("open" to open))
        }
        UNUserNotificationCenter.currentNotificationCenter().addNotificationRequest(UNNotificationRequest.requestWithIdentifier("new-$id", content, null)) { _ -> }
        return true
    }

    @OptIn(ExperimentalForeignApi::class)
    fun every(hours: Int) {
        val s = BGTaskScheduler.sharedScheduler
        if (hours <= 0) { s.cancelTaskRequestWithIdentifier(TASK); return }
        val r = BGAppRefreshTaskRequest(TASK).apply { earliestBeginDate = NSDate.dateWithTimeIntervalSinceNow(hours * 3600.0) }
        runCatching { s.submitTaskRequest(r, null) }
    }
}

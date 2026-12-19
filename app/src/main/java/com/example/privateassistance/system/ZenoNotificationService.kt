package com.example.privateassistance.system

import android.app.Notification
import android.os.Build
import android.os.Bundle
import android.os.Parcelable
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import com.example.privateassistance.assistant.DeviceActions
import com.example.privateassistance.assistant.ZenoNotifications

private const val TAG = "ZenoNotifications"

/**
 * Hears incoming WhatsApp chimes and keeps their text on this phone so Zeno can read
 * new messages aloud. Only messages that arrive AFTER this is switched on are kept:
 * WhatsApp encrypts everything and offers no history API, so old chats can only be read
 * from the open chat screen, never from here. Nothing leaves the phone.
 */
class ZenoNotificationService : NotificationListenerService() {

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        try {
            if (sbn == null) return
            if (sbn.packageName != DeviceActions.WHATSAPP && sbn.packageName != DeviceActions.WHATSAPP_BUSINESS) return
            if (sbn.isOngoing) return
            val notification = sbn.notification ?: return
            val extras = notification.extras ?: return
            val app = if (sbn.packageName == DeviceActions.WHATSAPP_BUSINESS) "WhatsApp Business" else "WhatsApp"
            ZenoNotifications.restoreIfNeeded(this)

            // Bundled conversations (MessagingStyle) carry each message as a Bundle in EXTRA_MESSAGES.
            var kept = 0
            for (msg in messagingMessages(extras)) {
                val sender = senderOf(msg, extras) ?: continue
                val text = msg.text?.toString()?.takeIf { it.isNotBlank() } ?: continue
                if (isJunkSummary(text)) continue
                ZenoNotifications.add(app, sender, text, msg.timestamp, notifKey = sbn.key)
                kept++
            }
            if (kept == 0) {
                val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
                val text = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
                    ?: extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
                    ?: return
                if (title.isEmpty() || text.isBlank() || isJunkSummary(text.trim())) return
                val at = notification.`when`.takeIf { it > 0 } ?: sbn.postTime
                ZenoNotifications.add(app, title, text.trim(), at, notifKey = sbn.key)
            }
            ZenoNotifications.persist(this)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to process notification", e)
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        try {
            if (sbn == null) return
            if (sbn.packageName != DeviceActions.WHATSAPP && sbn.packageName != DeviceActions.WHATSAPP_BUSINESS) return
            ZenoNotifications.restoreIfNeeded(this)
            if (ZenoNotifications.markRead(sbn.key)) {
                ZenoNotifications.persist(this)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to process removed notification", e)
        }
    }

    private fun messagingMessages(extras: Bundle): List<Notification.MessagingStyle.Message> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return emptyList()
        val parcelables = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            extras.getParcelableArray(Notification.EXTRA_MESSAGES, Parcelable::class.java)
        } else {
            @Suppress("DEPRECATION")
            extras.getParcelableArray(Notification.EXTRA_MESSAGES)
        } ?: return emptyList()
        return Notification.MessagingStyle.Message.getMessagesFromBundleArray(parcelables)
    }

    @Suppress("DEPRECATION")
    private fun senderOf(msg: Notification.MessagingStyle.Message, extras: Bundle): String? {
        val personName = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            msg.senderPerson?.name?.toString()?.takeIf { it.isNotBlank() }
        } else {
            null
        }
        return personName
            ?: msg.sender?.toString()?.takeIf { it.isNotBlank() }
            ?: extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
    }

    private fun isJunkSummary(text: String): Boolean {
        val t = text.lowercase()
        return t in setOf("checking for new messages", "receiving messages", "") ||
            Regex("^\\d+ new messages?$").matches(t) ||
            Regex("^\\d+ messages from \\d+ chats?$").matches(t)
    }
}

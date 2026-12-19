package com.example.privateassistance.wakeword

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Restores "Hey Zeno" after reboot or app update when enabled. On Android 14+, starting a
 * microphone service from the background may be blocked, in which case [WakeWordService.start]
 * posts the tap-to-resume notification instead.
 */
class WakeWordBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        WakeWord.sync(context.applicationContext)
    }
}

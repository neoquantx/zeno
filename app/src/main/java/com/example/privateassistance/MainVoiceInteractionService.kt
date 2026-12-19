package com.example.privateassistance

import android.os.Bundle
import android.service.voice.VoiceInteractionService
import com.example.privateassistance.wakeword.WakeWord

class MainVoiceInteractionService : VoiceInteractionService() {

    override fun onReady() {
        super.onReady()
        instance = this
        WakeWord.onProcessStarted(this)
    }

    override fun onDestroy() {
        super.onDestroy()
        if (instance == this) {
            instance = null
        }
    }

    fun showAssistantSession(fromPermission: Boolean = false) {
        val args = Bundle().apply {
            if (fromPermission) putBoolean(EXTRA_PERMISSION_RETURN, true)
        }
        showSession(args, 0)
    }

    /** Re-opens the compact phone-control bar after Android closed it mid-task. */
    fun showControlSession() {
        showSession(Bundle().apply { putBoolean(EXTRA_CONTROL, true) }, 0)
    }

    companion object {
        var instance: MainVoiceInteractionService? = null
            private set
    }
}

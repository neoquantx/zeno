package com.example.privateassistance.data

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class ZenoSettings(
    val onboardingDone: Boolean = false,
    val preferOnDevice: Boolean = true,
    /** BCP-47 tag, or empty to follow the system language. */
    val recognitionLanguage: String = "",
    val speechRate: Float = 1.0f,
    val speechPitch: Float = 1.0f,
    val haptics: Boolean = true,
    val continuousConversation: Boolean = false,
    val autoDismiss: Boolean = false,
    val saveHistory: Boolean = true,
    /** 0 keeps history forever. */
    val historyRetentionDays: Int = 30,
    val wakeWordEnabled: Boolean = false,
    /** Score at which "Hey Zeno" wakes Zeno; lower wakes more easily. */
    val wakeWordThreshold: Float = WAKE_THRESHOLD_RELAXED,
)

const val WAKE_THRESHOLD_RELAXED = 0.3f
const val WAKE_THRESHOLD_BALANCED = 0.5f
const val WAKE_THRESHOLD_STRICT = 0.8f

/** Synchronous, process-wide settings store shared by the activity and the assistant session. */
class SettingsRepository(context: Context) {

    private val prefs = context.getSharedPreferences("zeno_settings", Context.MODE_PRIVATE)
    private val state = MutableStateFlow(read())

    val settings: StateFlow<ZenoSettings> = state.asStateFlow()
    @get:Synchronized
    val current: ZenoSettings get() = state.value

    var micAsked: Boolean
        get() = prefs.getBoolean(KEY_MIC_ASKED, false)
        set(value) = prefs.edit { putBoolean(KEY_MIC_ASKED, value) }

    var callsAsked: Boolean
        get() = prefs.getBoolean(KEY_CALLS_ASKED, false)
        set(value) = prefs.edit { putBoolean(KEY_CALLS_ASKED, value) }

    @Synchronized
    fun update(transform: (ZenoSettings) -> ZenoSettings) {
        val next = transform(state.value).let { it.copy(speechRate = it.speechRate.coerceIn(0.25f, 2.0f), speechPitch = it.speechPitch.coerceIn(0.25f, 2.0f), wakeWordThreshold = it.wakeWordThreshold.coerceIn(0f, 1f), historyRetentionDays = it.historyRetentionDays.coerceAtLeast(0)) }
        if (next == state.value) return
        state.value = next
        prefs.edit {
            putBoolean(KEY_ONBOARDING_DONE, next.onboardingDone)
            putBoolean(KEY_PREFER_ON_DEVICE, next.preferOnDevice)
            putString(KEY_RECOGNITION_LANGUAGE, next.recognitionLanguage)
            putFloat(KEY_SPEECH_RATE, next.speechRate)
            putFloat(KEY_SPEECH_PITCH, next.speechPitch)
            putBoolean(KEY_HAPTICS, next.haptics)
            putBoolean(KEY_CONTINUOUS, next.continuousConversation)
            putBoolean(KEY_AUTO_DISMISS, next.autoDismiss)
            putBoolean(KEY_SAVE_HISTORY, next.saveHistory)
            putInt(KEY_RETENTION_DAYS, next.historyRetentionDays)
            putBoolean(KEY_WAKE_WORD, next.wakeWordEnabled)
            putFloat(KEY_WAKE_THRESHOLD, next.wakeWordThreshold)
        }
    }

    private fun read(): ZenoSettings {
        val d = ZenoSettings()
        return ZenoSettings(
            onboardingDone = prefs.getBoolean(KEY_ONBOARDING_DONE, d.onboardingDone),
            preferOnDevice = prefs.getBoolean(KEY_PREFER_ON_DEVICE, d.preferOnDevice),
            recognitionLanguage = prefs.getString(KEY_RECOGNITION_LANGUAGE, d.recognitionLanguage).orEmpty(),
            speechRate = prefs.getFloat(KEY_SPEECH_RATE, d.speechRate),
            speechPitch = prefs.getFloat(KEY_SPEECH_PITCH, d.speechPitch),
            haptics = prefs.getBoolean(KEY_HAPTICS, d.haptics),
            continuousConversation = prefs.getBoolean(KEY_CONTINUOUS, d.continuousConversation),
            autoDismiss = prefs.getBoolean(KEY_AUTO_DISMISS, d.autoDismiss),
            saveHistory = prefs.getBoolean(KEY_SAVE_HISTORY, d.saveHistory),
            historyRetentionDays = prefs.getInt(KEY_RETENTION_DAYS, d.historyRetentionDays),
            wakeWordEnabled = prefs.getBoolean(KEY_WAKE_WORD, d.wakeWordEnabled),
            wakeWordThreshold = prefs.getFloat(KEY_WAKE_THRESHOLD, d.wakeWordThreshold),
        )
    }

    private companion object {
        const val KEY_ONBOARDING_DONE = "onboarding_done"
        const val KEY_PREFER_ON_DEVICE = "prefer_on_device"
        const val KEY_RECOGNITION_LANGUAGE = "recognition_language"
        const val KEY_SPEECH_RATE = "speech_rate"
        const val KEY_SPEECH_PITCH = "speech_pitch"
        const val KEY_HAPTICS = "haptics"
        const val KEY_CONTINUOUS = "continuous_conversation"
        const val KEY_AUTO_DISMISS = "auto_dismiss"
        const val KEY_SAVE_HISTORY = "save_history"
        const val KEY_RETENTION_DAYS = "history_retention_days"
        const val KEY_WAKE_WORD = "wake_word_enabled"
        const val KEY_WAKE_THRESHOLD = "wake_word_threshold"
        const val KEY_MIC_ASKED = "mic_permission_asked"
        const val KEY_CALLS_ASKED = "call_permissions_asked"
    }
}

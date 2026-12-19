package com.example.privateassistance.assistant

import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.provider.AlarmClock
import android.provider.MediaStore
import android.provider.Settings
import android.text.format.DateFormat
import android.util.Log
import androidx.core.net.toUri
import java.util.Calendar
import java.util.Date

/** Direct device controls and intent builders. Everything here runs locally on the phone. */
class DeviceActions(private val context: Context) {

    private val cameraManager = context.getSystemService(CameraManager::class.java)
    private val audioManager = context.getSystemService(AudioManager::class.java)

    // ---- Flashlight ----

    private val torchCameraId: String? by lazy {
        try {
            cameraManager?.cameraIdList?.firstOrNull { id ->
                cameraManager.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
        } catch (e: Exception) {
            Log.w(TAG, "No torch camera", e)
            null
        }
    }

    fun hasFlashlight(): Boolean = torchCameraId != null

    /** Returns the new state, or null if the torch could not be changed (e.g. camera in use). */
    fun setFlashlight(state: Toggle): Boolean? {
        val id = torchCameraId ?: return null
        val target = when (state) {
            Toggle.On -> true
            Toggle.Off -> false
            Toggle.Flip -> !TorchState.isOn
        }
        return try {
            cameraManager?.setTorchMode(id, target)
            TorchState.isOn = target
            target
        } catch (e: Exception) {
            Log.w(TAG, "setTorchMode failed", e)
            null
        }
    }

    fun watchTorch() = TorchState.register(cameraManager)

    // ---- Volume ----

    /** Returns the resulting media volume as a percentage. */
    fun changeVolume(action: VolumeAction, percent: Int?): Int {
        val am = audioManager ?: return 0
        val stream = AudioManager.STREAM_MUSIC
        val max = am.getStreamMaxVolume(stream)
        val flags = AudioManager.FLAG_SHOW_UI
        when (action) {
            VolumeAction.Up -> repeat(2) { am.adjustStreamVolume(stream, AudioManager.ADJUST_RAISE, if (it == 0) flags else 0) }
            VolumeAction.Down -> repeat(2) { am.adjustStreamVolume(stream, AudioManager.ADJUST_LOWER, if (it == 0) flags else 0) }
            VolumeAction.Mute -> am.adjustStreamVolume(stream, AudioManager.ADJUST_MUTE, flags)
            VolumeAction.Unmute -> am.adjustStreamVolume(stream, AudioManager.ADJUST_UNMUTE, flags)
            VolumeAction.Max -> am.setStreamVolume(stream, max, flags)
            VolumeAction.Set -> am.setStreamVolume(stream, Math.round(max * (percent ?: 50) / 100f), flags)
        }
        val muted = am.isStreamMute(stream)
        return if (muted) 0 else Math.round(am.getStreamVolume(stream) * 100f / max)
    }

    // ---- Information ----

    fun timeText(now: Date = Date()): String = DateFormat.getTimeFormat(context).format(now)

    fun dateText(now: Date = Date()): String =
        java.text.SimpleDateFormat("EEEE, d MMMM yyyy", java.util.Locale.getDefault()).format(now)

    fun batteryPercent(): Int? {
        val bm = context.getSystemService(BatteryManager::class.java) ?: return null
        return bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).takeIf { it in 0..100 }
    }

    fun isCharging(): Boolean = context.getSystemService(BatteryManager::class.java)?.isCharging == true

    // ---- Intents ----

    fun alarmIntent(hour24: Int, minute: Int): Intent = Intent(AlarmClock.ACTION_SET_ALARM)
        .putExtra(AlarmClock.EXTRA_HOUR, hour24)
        .putExtra(AlarmClock.EXTRA_MINUTES, minute)
        .putExtra(AlarmClock.EXTRA_MESSAGE, "Zeno")
        .putExtra(AlarmClock.EXTRA_SKIP_UI, true)

    fun timerIntent(seconds: Int): Intent = Intent(AlarmClock.ACTION_SET_TIMER)
        .putExtra(AlarmClock.EXTRA_LENGTH, seconds.coerceIn(1, 86_400))
        .putExtra(AlarmClock.EXTRA_MESSAGE, "Zeno")
        .putExtra(AlarmClock.EXTRA_SKIP_UI, true)

    fun callIntent(number: String, direct: Boolean): Intent =
        Intent(if (direct) Intent.ACTION_CALL else Intent.ACTION_DIAL, Uri.fromParts("tel", number, null))

    fun messageIntent(number: String, body: String?): Intent =
        Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", number, null)).apply {
            if (!body.isNullOrBlank()) putExtra("sms_body", body)
        }

    /**
     * Opens a WhatsApp chat with [digits] (digits only, international format, no '+').
     * WhatsApp only opens chats by phone number, never by name: callers must resolve the
     * contact name to a number first. [preferredPackage] pins normal or Business WhatsApp.
     */
    fun whatsappChatIntent(digits: String, body: String?, preferredPackage: String? = null): Intent {
        val base = "https://wa.me/$digits" + (body?.takeIf { it.isNotBlank() }?.let { "?text=" + Uri.encode(it) }.orEmpty())
        return Intent(Intent.ACTION_VIEW, base.toUri()).apply {
            preferredPackage?.let { setPackage(it) }
        }
    }

    /** Digits WhatsApp needs: international format, no '+', spaces or dashes. Null when unusable. */
    fun whatsappDigits(number: String): String? {
        val digits = number.filter { it.isDigit() }
        // wa.me needs a full international number; anything shorter cannot be a real target.
        return digits.takeIf { it.length in 7..15 }
    }

    /** Installed WhatsApp packages in preference order (normal first, then Business). */
    fun installedWhatsAppPackages(): List<String> = listOf(WHATSAPP, WHATSAPP_BUSINESS).filter {
        try {
            context.packageManager.getPackageInfo(it, 0)
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
    }

    fun photoIntent(): Intent = Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)

    fun videoIntent(): Intent = Intent(MediaStore.INTENT_ACTION_VIDEO_CAMERA)

    fun settingsIntent(panel: SettingsPanel): Intent = Intent(
        when (panel) {
            SettingsPanel.WiFi -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) Settings.Panel.ACTION_WIFI else Settings.ACTION_WIFI_SETTINGS
            SettingsPanel.MobileData -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) Settings.Panel.ACTION_INTERNET_CONNECTIVITY else Settings.ACTION_DATA_ROAMING_SETTINGS
            SettingsPanel.Nfc -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) Settings.Panel.ACTION_NFC else Settings.ACTION_NFC_SETTINGS
            SettingsPanel.Sound -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) Settings.Panel.ACTION_VOLUME else Settings.ACTION_SOUND_SETTINGS
            SettingsPanel.Bluetooth -> Settings.ACTION_BLUETOOTH_SETTINGS
            SettingsPanel.Location -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
            SettingsPanel.Display -> Settings.ACTION_DISPLAY_SETTINGS
            SettingsPanel.Airplane -> Settings.ACTION_AIRPLANE_MODE_SETTINGS
            SettingsPanel.Battery -> Settings.ACTION_BATTERY_SAVER_SETTINGS
            SettingsPanel.Settings -> Settings.ACTION_SETTINGS
        },
    )

    fun navigateIntent(destination: String): Intent =
        Intent(Intent.ACTION_VIEW, ("google.navigation:q=" + Uri.encode(destination)).toUri())

    fun webSearchIntent(query: String): Intent =
        Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, query)

    fun youtubeSearchIntent(query: String): Intent = Intent(Intent.ACTION_SEARCH)
        .setPackage(YOUTUBE)
        .putExtra("query", query)

    fun mediaSearchIntent(query: String): Intent = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH)
        .putExtra(SearchManager.QUERY, query)
        .putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")

    companion object {
        private const val TAG = "ZenoDeviceActions"
        const val YOUTUBE = "com.google.android.youtube"
        const val WHATSAPP = "com.whatsapp"
        const val WHATSAPP_BUSINESS = "com.whatsapp.w4b"

        /**
         * Converts a spoken alarm time to 24-hour form. Without AM/PM, picks whichever of the two
         * readings comes next, which is what people mean by "set an alarm for 7".
         */
        fun resolveAlarmHour(hour: Int, minute: Int, meridiem: Meridiem?, now: Calendar): Int {
            if (meridiem == Meridiem.AM) return if (hour == 12) 0 else hour
            if (meridiem == Meridiem.PM) return if (hour == 12) 12 else hour + 12
            if (hour == 0 || hour >= 13) return hour
            val am = if (hour == 12) 0 else hour
            val pm = am + 12
            val nowMinutes = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
            val amMinutes = am * 60 + minute
            val pmMinutes = pm * 60 + minute
            return when {
                amMinutes > nowMinutes -> am
                pmMinutes > nowMinutes -> pm
                else -> am
            }
        }
    }
}

private object TorchState {
    @Volatile var isOn = false
    @Volatile private var registered = false

    @Synchronized
    fun register(manager: CameraManager?) {
        if (registered || manager == null) return
        registered = true
        manager.registerTorchCallback(
            object : CameraManager.TorchCallback() {
                override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
                    isOn = enabled
                }
            },
            null,
        )
    }
}

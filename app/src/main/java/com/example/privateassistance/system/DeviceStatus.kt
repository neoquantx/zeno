package com.example.privateassistance.system

import android.Manifest
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.service.voice.VoiceInteractionService
import android.speech.SpeechRecognizer
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.privateassistance.MainVoiceInteractionService
import com.example.privateassistance.control.ZenoControlService

enum class SpeechEngine { OnDevice, Cloud, Unavailable }

data class SystemStatus(
    val micGranted: Boolean = false,
    val isDefaultAssistant: Boolean = false,
    val speechEngine: SpeechEngine = SpeechEngine.Unavailable,
    val batteryUnrestricted: Boolean = false,
    val hasInternetPermission: Boolean = false,
    val contactsGranted: Boolean = false,
    val callGranted: Boolean = false,
    val phoneControlEnabled: Boolean = false,
    val notificationsGranted: Boolean = false,
    val notificationAccessEnabled: Boolean = false,
)

fun readSystemStatus(context: Context): SystemStatus {
    val onDevice = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
        SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
    val engine = when {
        onDevice -> SpeechEngine.OnDevice
        SpeechRecognizer.isRecognitionAvailable(context) -> SpeechEngine.Cloud
        else -> SpeechEngine.Unavailable
    }
    val power = context.getSystemService(PowerManager::class.java)
    return SystemStatus(
        micGranted = isMicGranted(context),
        isDefaultAssistant = VoiceInteractionService.isActiveService(
            context,
            ComponentName(context, MainVoiceInteractionService::class.java),
        ),
        speechEngine = engine,
        batteryUnrestricted = power?.isIgnoringBatteryOptimizations(context.packageName) == true,
        hasInternetPermission = requestsPermission(context, Manifest.permission.INTERNET),
        contactsGranted = isGranted(context, Manifest.permission.READ_CONTACTS),
        callGranted = isGranted(context, Manifest.permission.CALL_PHONE),
        phoneControlEnabled = ZenoControlService.isEnabled(context),
        notificationsGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            isGranted(context, Manifest.permission.POST_NOTIFICATIONS),
        notificationAccessEnabled = try {
            androidx.core.app.NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)
        } catch (_: Exception) {
            false
        },
    )
}

private fun isGranted(context: Context, permission: String): Boolean =
    ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

fun isMicGranted(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
        PackageManager.PERMISSION_GRANTED

private fun requestsPermission(context: Context, permission: String): Boolean = try {
    val info = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
    info.requestedPermissions?.contains(permission) == true
} catch (e: PackageManager.NameNotFoundException) {
    false
}

object SystemScreens {
    private const val TAG = "ZenoSystemScreens"

    fun openAssistantSettings(context: Context) = startFirst(
        context,
        Intent(Settings.ACTION_VOICE_INPUT_SETTINGS),
        Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS),
        Intent(Settings.ACTION_SETTINGS),
    )

    @SuppressLint("BatteryLife")
    fun requestBatteryExemption(context: Context) = startFirst(
        context,
        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, packageUri(context)),
        Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
        appDetailsIntent(context),
    )

    fun openAppDetails(context: Context) = startFirst(context, appDetailsIntent(context))

    fun openAccessibilitySettings(context: Context) = startFirst(context, accessibilitySettingsIntent(context))

    /** Accessibility settings, asking (where supported) to highlight Zeno's entry. */
    fun accessibilitySettingsIntent(context: Context): Intent {
        val component = ComponentName(context, ZenoControlService::class.java).flattenToString()
        return Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            .putExtra(EXTRA_FRAGMENT_ARG_KEY, component)
            .putExtra(EXTRA_SHOW_FRAGMENT_ARGUMENTS, Bundle().apply { putString(EXTRA_FRAGMENT_ARG_KEY, component) })
    }

    private const val EXTRA_FRAGMENT_ARG_KEY = ":settings:fragment_args_key"
    private const val EXTRA_SHOW_FRAGMENT_ARGUMENTS = ":settings:show_fragment_args"

    private fun appDetailsIntent(context: Context) =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri(context))

    private fun packageUri(context: Context): Uri = Uri.fromParts("package", context.packageName, null)

    private fun startFirst(context: Context, vararg intents: Intent): Boolean {
        for (intent in intents) {
            try {
                context.startActivity(intent)
                return true
            } catch (e: ActivityNotFoundException) {
                Log.w(TAG, "No activity for ${intent.action}", e)
            } catch (e: SecurityException) {
                Log.w(TAG, "Not allowed to open ${intent.action}", e)
            }
        }
        return false
    }
}

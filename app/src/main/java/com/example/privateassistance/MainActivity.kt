package com.example.privateassistance

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.example.privateassistance.system.SystemScreens
import com.example.privateassistance.system.SystemStatus
import com.example.privateassistance.system.isMicGranted
import com.example.privateassistance.system.readSystemStatus
import com.example.privateassistance.ui.ZenoActions
import com.example.privateassistance.ui.ZenoApp
import com.example.privateassistance.ui.home.PermissionGateScreen
import com.example.privateassistance.ui.theme.ZenoTheme
import com.example.privateassistance.wakeword.WakeWord

const val ACTION_REQUEST_RECORD_AUDIO = "com.example.privateassistance.REQUEST_RECORD_AUDIO"
const val ACTION_REQUEST_PERMISSIONS = "com.example.privateassistance.REQUEST_PERMISSIONS"
const val EXTRA_PERMISSIONS = "com.example.privateassistance.EXTRA_PERMISSIONS"
const val ACTION_OPEN_WAKE_WORD = "com.example.privateassistance.OPEN_WAKE_WORD"
private const val TAG = "PrivateAssistancePerm"

class MainActivity : ComponentActivity(), ZenoActions {

    /** Bumped on resume and after permission results so status-driven UI re-reads system state. */
    private var statusVersion by mutableIntStateOf(0)
    private var hint by mutableStateOf<String?>(null)
    private var openWakeWord by mutableStateOf(false)
    private var returnToSessionAfterPermission = false

    private val micPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            Log.i(TAG, "Mic permission result: granted=$granted")
            WakeWord.sync(this)
            if (returnToSessionAfterPermission) {
                returnToSessionAfterPermission = false
                returnToSessionAndFinish(fromPermission = true)
            } else {
                statusVersion++
            }
        }

    private val multiPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
            Log.i(TAG, "Permissions result: $result")
            WakeWord.sync(this)
            if (returnToSessionAfterPermission) {
                returnToSessionAfterPermission = false
                returnToSessionAndFinish(fromPermission = true)
            } else {
                statusVersion++
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Log.i(TAG, "MainActivity.onCreate - action=${intent?.action}")

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )

        if (handleIntent(intent)) return

        setContent {
            val status = remember(statusVersion) { readSystemStatus(this) }
            ZenoApp(
                app = zeno,
                status = status,
                hint = hint,
                actions = this,
                openWakeWord = openWakeWord,
                onWakeWordOpened = { openWakeWord = false },
            )
        }
    }

    override fun onResume() {
        super.onResume()
        hint = null
        statusVersion++
        // Android 14 only lets a microphone service start while Zeno is on screen, so (re)start it here.
        WakeWord.sync(this)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        Log.i(TAG, "MainActivity.onNewIntent - action=${intent.action}")
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?): Boolean {
        if (intent?.action == ACTION_REQUEST_RECORD_AUDIO) {
            val granted = isMicGranted(this)

            Log.i(TAG, "handleIntent: ACTION_REQUEST_RECORD_AUDIO - currentPermissionGranted=$granted")

            if (!granted) {
                zeno.settings.micAsked = true
                setContent { ZenoTheme { PermissionGateScreen() } }
                returnToSessionAfterPermission = true
                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            } else {
                returnToSessionAndFinish(fromPermission = true)
            }
            return true
        } else if (intent?.action == ACTION_REQUEST_PERMISSIONS) {
            val allowed = setOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE, Manifest.permission.POST_NOTIFICATIONS)
            val requested: Array<String> = intent.getStringArrayExtra(EXTRA_PERMISSIONS)?.filterNotNull()?.filter { it in allowed }?.toTypedArray() ?: emptyArray()
            if (requested.isEmpty()) {
                returnToSessionAfterPermission = false
                finish()
                return true
            }
            Log.i(TAG, "handleIntent: ACTION_REQUEST_PERMISSIONS ${requested.toList()}")
            setContent { ZenoTheme { PermissionGateScreen() } }
            returnToSessionAfterPermission = true
            multiPermissionLauncher.launch(requested)
            return true
        } else if (intent?.action == Intent.ACTION_ASSIST) {
            Log.i(TAG, "handleIntent: ACTION_ASSIST")
            returnToSessionAndFinish()
            return true
        } else if (intent?.action == ACTION_OPEN_WAKE_WORD) {
            openWakeWord = true
        }
        return false
    }

    override fun talk(status: SystemStatus) {
        when {
            !status.micGranted -> requestMicrophone()
            !status.isDefaultAssistant ->
                hint = "Set Zeno as your digital assistant first. Tap SET, then choose Zeno."
            else -> {
                val service = MainVoiceInteractionService.instance
                if (service != null) {
                    hint = null
                    service.showAssistantSession()
                } else {
                    hint = "Assistant service is starting up · try again in a moment"
                }
            }
        }
    }

    override fun requestMicrophone() {
        // After a permanent denial the system dialog no longer appears, so send the user to App info instead.
        val permanentlyDenied = zeno.settings.micAsked &&
            !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)
        if (permanentlyDenied) {
            SystemScreens.openAppDetails(this)
        } else {
            zeno.settings.micAsked = true
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    override fun requestCallPermissions() {
        val missing = listOf(Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE).filter {
            checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) return
        val permanentlyDenied = zeno.settings.callsAsked && missing.none { shouldShowRequestPermissionRationale(it) }
        if (permanentlyDenied) {
            SystemScreens.openAppDetails(this)
        } else {
            zeno.settings.callsAsked = true
            multiPermissionLauncher.launch(missing.toTypedArray())
        }
    }

    override fun openAssistantSettings() {
        SystemScreens.openAssistantSettings(this)
    }

    override fun requestBatteryExemption() {
        SystemScreens.requestBatteryExemption(this)
    }

    override fun openAppDetails() {
        SystemScreens.openAppDetails(this)
    }

    override fun openAccessibilitySettings() {
        SystemScreens.openAccessibilitySettings(this)
    }

    override fun setWakeWord(enabled: Boolean) {
        zeno.settings.update { it.copy(wakeWordEnabled = enabled) }
        if (enabled) {
            val missing = buildList {
                if (!isMicGranted(this@MainActivity)) add(Manifest.permission.RECORD_AUDIO)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                ) {
                    add(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
            if (missing.isNotEmpty()) {
                // The result callback starts listening once the microphone is allowed.
                multiPermissionLauncher.launch(missing.toTypedArray())
                return
            }
        }
        WakeWord.sync(this)
    }

    private fun returnToSessionAndFinish(fromPermission: Boolean = false) {
        Log.i(TAG, "returnToSessionAndFinish - showing assistant session (fromPermission=$fromPermission)")
        MainVoiceInteractionService.instance?.showAssistantSession(fromPermission)
        finish()
    }
}

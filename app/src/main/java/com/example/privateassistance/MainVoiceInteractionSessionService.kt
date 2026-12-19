package com.example.privateassistance

import android.Manifest
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Rect
import android.media.AudioAttributes
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import com.example.privateassistance.assistant.Action
import com.example.privateassistance.assistant.Command
import com.example.privateassistance.assistant.CommandParser
import com.example.privateassistance.assistant.Effect
import com.example.privateassistance.assistant.Pending
import com.example.privateassistance.assistant.Turn
import com.example.privateassistance.assistant.ZenoBrain
import com.example.privateassistance.control.ZenoControlService
import com.example.privateassistance.ui.assistant.AssistantOverlay
import com.example.privateassistance.ui.assistant.OverlayCard
import com.example.privateassistance.ui.assistant.OverlayChoice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.example.privateassistance.ui.assistant.AssistantPhase
import com.example.privateassistance.ui.assistant.AssistantUiState
import com.example.privateassistance.ui.assistant.ComposeSessionHost
import com.example.privateassistance.ui.theme.ZenoTheme
import com.example.privateassistance.wakeword.WakeWord
import java.io.File
import java.util.Locale

private const val TAG_TTS = "PrivateAssistanceTTS"
private const val TAG_SESSION = "PrivateAssistanceSession"
private const val STATUS_STANDBY = "Standby · tap the core to talk"
private const val AUTO_DISMISS_DELAY_MS = 2500L
private const val LAUNCH_DELAY_MS = 900L

/** Time for the full overlay to slide away before Zeno touches the app underneath. */
private const val OVERLAY_ASIDE_MS = 420L
/** After the window shrinks to the bar, time for Android to report the app underneath again. */
private const val WINDOW_RESIZE_SETTLE_MS = 250L
private const val COMPACT_WINDOW_MARGIN_DP = 8
private const val COMPACT_WINDOW_DEFAULT_DP = 160
private const val DEBUG_POLL_MS = 400L
/** After an action, a system-initiated hide within this window (e.g. "go home") brings the bar back. */
private const val EXPECTED_HIDE_MS = 3000L
private const val RESHOW_DELAY_MS = 450L
private const val LISTEN_AFTER_LAUNCH_MS = 700L
private const val CONTROL_SILENT_RETRIES = 2
private const val CONTROL_IDLE_MS = 15_000L

/** showSession() extra: resume the compact phone-control bar instead of opening the full overlay. */
const val EXTRA_CONTROL = "com.example.privateassistance.EXTRA_CONTROL"
/** showSession() extra: returning directly from MainActivity's permission prompt. */
const val EXTRA_PERMISSION_RETURN = "com.example.privateassistance.EXTRA_PERMISSION_RETURN"

class MainVoiceInteractionSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession {
        return MainVoiceInteractionSession(this)
    }
}

class MainVoiceInteractionSession(context: Context) :
    VoiceInteractionSession(context), TextToSpeech.OnInitListener {

    private sealed interface PendingAction {
        data object RequestMicrophone : PendingAction
        data object OpenAppSettings : PendingAction
        data class RequestPermissions(val permissions: List<String>) : PendingAction
    }

    private val ui = AssistantUiState()
    private val host = ComposeSessionHost()
    private val mainHandler = Handler(Looper.getMainLooper())

    private var speechRecognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var isTtsReady = false
    private var ttsFailed = false
    private var ttsTriedFallbackEngine = false
    private var isRequestingPermission = false
    private var expectingPermissionReturn = false
    private var pendingSpeechText: String? = null
    private var pendingAction: PendingAction? = null
    private var failedOnDeviceLang: String? = null
    private var retriedDisconnect = false
    private var usingOnDeviceRecognizer = false
    private var recognizerActive = false
    private val app = context.zeno
    private val autoDismiss = Runnable { if (ui.phase == AssistantPhase.Idle) hide() }

    private val brain = ZenoBrain(context, app.learnedContacts, app.learnedActions)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var commandJob: Job? = null
    private var pendingQuestion: Pending? = null
    private var pendingLaunch: Runnable? = null
    private var pendingChain: Runnable? = null

    /** The command to re-run once the user returns from a permission prompt. */
    private var retryAfterPermission: String? = null

    /** Last top-level command, as opposed to answers like "yes" given to a follow-up question. */
    private var lastCommandText: String? = null
    private var awaitingPermissions: List<String> = emptyList()

    /** Zeno is working inside another app: compact bar, touch-through, keeps listening. */
    private var controlMode = false
    private var compactRegion: Rect? = null
    private var expectHideUntil = 0L
    private var silentRetries = 0
    private var overlayView: View? = null
    private val controlIdle = Runnable { if (controlMode && ui.phase == AssistantPhase.Idle) dismiss() }
    private var fullWindowLayout: WindowManager.LayoutParams? = null
    // Debug builds only: `adb shell run-as <pkg>` can drop a command into files/debug_say.txt to test without a microphone.
    // No other app can write there, and release builds never look.
    private val debugInjection = (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
    private val debugPoll = object : Runnable {
        override fun run() {
            val file = File(context.filesDir, "debug_say.txt")
            if (file.exists()) {
                val text = file.readText().trim()
                file.delete()
                if (text.isNotEmpty()) {
                    Log.i(TAG_SESSION, "Debug command: \"$text\"")
                    cancelRecognizer()
                    ui.transcript = text
                    runCommand(text)
                }
            }
            if (ui.visible) mainHandler.postDelayed(this, DEBUG_POLL_MS)
        }
    }
    private var shrinkPending = false
    private val shrinkWindow = Runnable {
        shrinkPending = false
        if (controlMode) fitWindowToBar()
    }
    private val listenAfterLaunch = Runnable {
        if (controlMode && ui.visible && tts?.isSpeaking != true && ui.phase != AssistantPhase.Listening) startListeningIfPermitted()
    }

    override fun onCreateContentView(): View {
        initTts()
        brain.prepare()
        return host.createView(context) {
            val settings by app.settings.settings.collectAsState()
            ZenoTheme(hapticsEnabled = settings.haptics) {
                AssistantOverlay(
                    state = ui,
                    onCoreTap = ::onCoreTapped,
                    onAction = ::onActionTapped,
                    onDismiss = ::userDismiss,
                    onChoice = ::onChoiceTapped,
                    onCancelChoice = ::onCancelChoice,
                    onCompactBounds = ::onCompactBounds,
                )
            }
        }.also {
            // Lets the phone-control service recognise (and skip) this overlay window.
            it.id = R.id.zeno_overlay
            overlayView = it
        }
    }

    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        // Before anything here starts the speech recognizer, the wake-word detector must let go of the mic.
        WakeWord.onSessionShown()
        host.onShow()
        app.history.prune(app.settings.current.historyRetentionDays)
        ui.turn++
        ui.visible = true
        if (debugInjection) {
            mainHandler.removeCallbacks(debugPoll)
            mainHandler.postDelayed(debugPoll, DEBUG_POLL_MS)
        }

        if (args?.getBoolean(EXTRA_CONTROL) == true) {
            enterControlMode()
            if (tts?.isSpeaking == true) {
                ui.phase = AssistantPhase.Speaking
                ui.status = "Responding"
            } else if (pendingChain != null) {
                ui.phase = AssistantPhase.Thinking
                ui.status = "Working"
            } else {
                startListeningIfPermitted()
            }
            return
        }
        exitControlMode()

        val returnedFromPermission = args?.getBoolean(EXTRA_PERMISSION_RETURN) == true
        expectingPermissionReturn = false
        val retry = retryAfterPermission
        if (returnedFromPermission && retry != null && awaitingPermissions.isNotEmpty()) {
            val denied = awaitingPermissions.filter {
                ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
            }
            retryAfterPermission = null
            awaitingPermissions = emptyList()
            setAction(null)
            if (Manifest.permission.CALL_PHONE in denied) brain.dialFallback = true
            pendingQuestion = null
            if (denied.isEmpty() || Manifest.permission.CALL_PHONE in denied) {
                clearTurnUi()
                ui.transcript = retry
                ui.response = ""
                runCommand(retry)
                return
            }
            clearTurnUi()
            ui.transcript = retry
            enterStandby("Permission denied")
            ui.response = "I can't do that without access. You can grant it any time in Settings → App info."
            return
        }
        retryAfterPermission = null
        awaitingPermissions = emptyList()
        setAction(null)

        ui.transcript = ""
        ui.response = ""
        clearTurnUi()
        pendingQuestion = null
        startListeningIfPermitted()
    }

    private fun clearTurnUi() {
        ui.card = null
        ui.choices = emptyList()
        ui.cancellable = false
    }

    /** Resolves [spoken] (a new command or an answer to a pending question) off the main thread. */
    private fun runCommand(spoken: String) {
        commandJob?.cancel()
        cancelPendingChain()
        cancelRecognizer()
        tts?.stop()
        pendingSpeechText = null
        ui.phase = AssistantPhase.Thinking
        ui.status = "Processing"
        val question = pendingQuestion
        if (question == null) lastCommandText = spoken
        val readsScreen = question == null && ZenoControlService.instance != null &&
            CommandParser.parse(spoken).let {
                it is Command.Tap || it is Command.TypeText || it is Command.ClearText || it is Command.PressKey
            }
        commandJob = scope.launch {
            // These commands look at the screen while being understood, so the app must already be uncovered.
            if (readsScreen && !controlMode) {
                enterControlMode()
                ui.phase = AssistantPhase.Thinking
                ui.status = "Looking"
                delay(OVERLAY_ASIDE_MS + WINDOW_RESIZE_SETTLE_MS)
            }
            val turn = try {
                withContext(Dispatchers.Default) {
                    if (question != null) brain.answer(question, spoken) else brain.handle(spoken)
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                Log.e(TAG_SESSION, "Brain failed for \"$spoken\"", e)
                Turn("Something went wrong while doing that.")
            }
            if (!isActive || !ui.visible) return@launch
            applyTurn(spoken, turn)
        }
    }

    private fun applyTurn(spoken: String, turn: Turn) {
        val control = turn.effect as? Effect.Control
        if (control != null) {
            runControl(spoken, control, turn)
            return
        }
        pendingQuestion = turn.pending
        ui.response = turn.reply
        ui.card = turn.card?.let { OverlayCard(it.name, it.number, it.detail) }
        ui.choices = turn.choices.map { OverlayChoice(it.title, it.detail) }
        ui.cancellable = turn.pending is Pending.ChooseContact ||
            turn.pending is Pending.ChooseApp ||
            turn.pending is Pending.ChooseTarget ||
            turn.pending is Pending.Teach

        if (turn.permissions.isNotEmpty()) {
            // The grant button lives in the full overlay.
            exitControlMode()
            retryAfterPermission = lastCommandText ?: spoken
            setAction(PendingAction.RequestPermissions(turn.permissions))
        } else {
            setAction(null)
        }

        if (app.settings.current.saveHistory) {
            val reply = turn.historySummary
                ?: if (turn.showsScreen) "Described the screen · screen contents are never saved" else turn.reply
            app.history.add(spoken, reply, usingOnDeviceRecognizer)
        }

        when (val effect = turn.effect) {
            is Effect.Launch -> {
                // Brief pause so the user sees who/what is being opened; dismissing the overlay cancels it.
                val launch = Runnable {
                    pendingLaunch = null
                    val hasChain = turn.chainSteps.isNotEmpty() || !turn.chainSeek.isNullOrBlank() || !turn.autoReadChatFor.isNullOrBlank()
                    val keep = effect.keepListening || hasChain
                    launchExternal(effect.intent, keep, startListeningAfter = !hasChain)
                    // Screen-aware plan: after the app opens, re-read the screen and tap each
                    // step in order (e.g. Reddit inbox, then chat), skipping steps already visible.
                    val steps = turn.chainSteps
                    if (steps.isNotEmpty()) {
                        val task = Runnable {
                            pendingChain = null
                            // The user may have stopped Zeno while the app was opening: never touch the screen then.
                            if (!controlMode || !ui.visible) {
                                Log.i(TAG_SESSION, "Chain steps dropped: session ended")
                                return@Runnable
                            }
                            Log.i(TAG_SESSION, "Chain steps: $steps")
                            runControl(
                                spoken,
                                Effect.Control(Action.TapSteps(steps, turn.chainGoal ?: steps.last()), ""),
                                turn,
                            )
                        }
                        pendingChain = task
                        mainHandler.postDelayed(task, 2500)
                    }
                    // "Go to X and tell me Y": the app is open; quote the answer on its screen.
                    val seek = turn.chainSeek
                    if (!seek.isNullOrBlank()) {
                        val task = Runnable {
                            pendingChain = null
                            if (!controlMode || !ui.visible) {
                                Log.i(TAG_SESSION, "Chain seek dropped: session ended")
                                return@Runnable
                            }
                            runControl(spoken, Effect.Control(Action.SeekInApp(null, seek), ""), turn)
                        }
                        pendingChain = task
                        mainHandler.postDelayed(task, 2500)
                    }
                    // "Read messages from X": the chat is now opening; read its chat screen once it appears.
                    val chatWho = turn.autoReadChatFor
                    if (!chatWho.isNullOrBlank()) {
                        val task = Runnable {
                            pendingChain = null
                            if (!controlMode || !ui.visible) {
                                Log.i(TAG_SESSION, "Auto-read dropped: session ended")
                                return@Runnable
                            }
                            Log.i(TAG_SESSION, "Auto-read chat for $chatWho")
                            runControl(spoken, Effect.Control(Action.ReadChatScreen(chatWho), ""), turn)
                        }
                        pendingChain = task
                        mainHandler.postDelayed(task, 2200)
                    }
                }
                pendingLaunch = launch
                mainHandler.postDelayed(launch, LAUNCH_DELAY_MS)
            }
            Effect.Dismiss -> {
                speakResponse(turn.speech)
                dismiss()
                return
            }
            is Effect.Control, null -> Unit
        }

        speakResponse(turn.speech)
    }

    /** Shrinks Zeno out of the way, then performs the screen action and reports what happened. */
    private fun runControl(spoken: String, effect: Effect.Control, origin: Turn) {
        commandJob?.cancel()
        cancelPendingChain()
        cancelRecognizer()
        tts?.stop()
        pendingSpeechText = null
        val wasCompact = controlMode
        pendingQuestion = null
        clearTurnUi()
        setAction(null)
        enterControlMode()
        ui.phase = AssistantPhase.Thinking
        ui.status = "Working"
        ui.response = ""
        commandJob = scope.launch {
            if (!wasCompact) delay(OVERLAY_ASIDE_MS + WINDOW_RESIZE_SETTLE_MS)
            if (!isActive || !ui.visible) return@launch
            expectHide()
            val result = try {
                withContext(Dispatchers.Default) {
                    brain.act(effect, cancelled = { !isActive || !ui.visible })
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                Log.e(TAG_SESSION, "Screen action failed for \"$spoken\"", e)
                Turn("Something went wrong while doing that.")
            }
            if (!isActive || !ui.visible) return@launch
            // Keep the Undo offer from the confirmation that led here.
            val merged = if (result.pending == null && result.effect == null && origin.pending != null) {
                result.copy(pending = origin.pending, choices = origin.choices)
            } else {
                result
            }
            applyTurn(spoken, merged)
        }
    }

    private fun launchExternal(intent: Intent, keepListening: Boolean = false, startListeningAfter: Boolean = keepListening) {
        try {
            if (keepListening) {
                enterControlMode()
                expectHide()
            }
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            if (keepListening) {
                if (startListeningAfter) mainHandler.postDelayed(listenAfterLaunch, LISTEN_AFTER_LAUNCH_MS)
            } else {
                dismiss()
            }
        } catch (e: ActivityNotFoundException) {
            Log.w(TAG_SESSION, "No app for ${intent.action}", e)
            enterStandby("No app on this phone can do that")
        } catch (e: SecurityException) {
            Log.w(TAG_SESSION, "Not allowed: ${intent.action}", e)
            enterStandby("Android blocked that action")
        }
    }

    private fun onChoiceTapped(index: Int) {
        val question = pendingQuestion ?: return
        commandJob?.cancel()
        tts?.stop()
        cancelRecognizer()
        val label = ui.choices.getOrNull(index)?.title ?: return
        ui.transcript = label
        ui.phase = AssistantPhase.Thinking
        commandJob = scope.launch {
            val turn = withContext(Dispatchers.Default) { brain.choose(question, index) }
            if (!isActive || !ui.visible) return@launch
            applyTurn(label, turn)
        }
    }

    private fun onCancelChoice() {
        commandJob?.cancel()
        tts?.stop()
        cancelRecognizer()
        pendingQuestion = null
        clearTurnUi()
        ui.response = "Okay, cancelled."
        if (controlMode) startListeningIfPermitted() else enterStandby()
    }

    private fun userDismiss() {
        tts?.stop()
        pendingSpeechText = null
        dismiss()
    }

    /** Leaves phone control and closes the overlay. */
    private fun dismiss() {
        commandJob?.cancel()
        commandJob = null
        pendingLaunch?.let { mainHandler.removeCallbacks(it) }
        pendingLaunch = null
        cancelPendingChain()
        exitControlMode()
        expectHideUntil = 0L
        hide()
    }

    private fun cancelPendingChain() {
        pendingChain?.let { mainHandler.removeCallbacks(it) }
        pendingChain = null
    }

    private fun cancelRecognizer() {
        if (!recognizerActive) return
        recognizerActive = false
        runCatching { speechRecognizer?.cancel() }
    }

    private fun expectHide() {
        expectHideUntil = SystemClock.uptimeMillis() + EXPECTED_HIDE_MS
    }

    private fun enterControlMode() {
        mainHandler.removeCallbacks(controlIdle)
        if (controlMode) return
        controlMode = true
        silentRetries = 0
        ui.compact = true
        ui.card = null
        setPassThrough(true)
    }

    private fun exitControlMode() {
        mainHandler.removeCallbacks(controlIdle)
        mainHandler.removeCallbacks(listenAfterLaunch)
        if (!controlMode) return
        controlMode = false
        ui.compact = false
        compactRegion = null
        setPassThrough(false)
    }

    /** In control mode the app below keeps input focus, so back, the keyboard and IME actions reach it. */
    private fun setPassThrough(enabled: Boolean) {
        val w = window?.window ?: return
        val passThrough = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
        if (enabled) {
            if (fullWindowLayout == null) fullWindowLayout = WindowManager.LayoutParams().apply { copyFrom(w.attributes) }
            w.addFlags(passThrough)
            // Shrink only once the full overlay has slid away, so its exit animation isn't cut off.
            mainHandler.removeCallbacks(shrinkWindow)
            shrinkPending = true
            mainHandler.postDelayed(shrinkWindow, OVERLAY_ASIDE_MS)
        } else {
            mainHandler.removeCallbacks(shrinkWindow)
            shrinkPending = false
            val full = fullWindowLayout
            if (full != null) {
                w.attributes = full
                fullWindowLayout = null
            } else {
                w.clearFlags(passThrough)
            }
        }
        overlayView?.requestLayout()
    }

    /**
     * Android leaves apps out of the accessibility window list when a full-screen window covers them,
     * even one that only accepts touches on the bar. So the window itself must shrink to the bar.
     */
    private fun fitWindowToBar() {
        val w = window?.window ?: return
        val density = context.resources.displayMetrics.density
        val height = compactRegion?.let { it.bottom + (COMPACT_WINDOW_MARGIN_DP * density).toInt() }
            ?: (COMPACT_WINDOW_DEFAULT_DP * density).toInt()
        val lp = w.attributes
        if (lp.gravity == Gravity.TOP && lp.height == height && lp.width == WindowManager.LayoutParams.MATCH_PARENT) return
        w.setGravity(Gravity.TOP)
        w.setLayout(WindowManager.LayoutParams.MATCH_PARENT, height)
        Log.i(TAG_SESSION, "Control bar window height=$height")
    }

    private fun onCompactBounds(bounds: Rect) {
        if (bounds == compactRegion) return
        compactRegion = bounds
        if (controlMode && fullWindowLayout != null && !shrinkPending) fitWindowToBar()
        overlayView?.requestLayout()
    }

    override fun onComputeInsets(outInsets: Insets) {
        super.onComputeInsets(outInsets)
        if (!controlMode) return
        // Only the bar takes touches; everything else falls through to the app underneath.
        outInsets.touchableInsets = Insets.TOUCHABLE_INSETS_REGION
        outInsets.touchableRegion.set(compactRegion ?: Rect())
    }

    private fun onControlSilence() {
        if (silentRetries < CONTROL_SILENT_RETRIES) {
            silentRetries++
            startListeningIfPermitted()
        } else {
            enterStandby("Paused · tap to talk")
            mainHandler.postDelayed(controlIdle, CONTROL_IDLE_MS)
        }
    }

    private fun initTts(enginePackage: String? = null) {
        Log.d(TAG_TTS, "Initializing TextToSpeech engine (override=$enginePackage)...")
        tts = try {
            if (!enginePackage.isNullOrBlank()) {
                TextToSpeech(context, this, enginePackage)
            } else {
                TextToSpeech(context, this)
            }
        } catch (e: Exception) {
            Log.e(TAG_TTS, "Exception during TTS initialization", e)
            onTtsUnavailable("Voice output failed to start")
            null
        }
    }

    override fun onInit(status: Int) {
        Log.d(TAG_TTS, "onInit callback received: status=$status (SUCCESS=${TextToSpeech.SUCCESS})")

        if (status == TextToSpeech.SUCCESS) {
            val audioAttributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()

            tts?.setAudioAttributes(audioAttributes)

            var langResult = tts?.setLanguage(Locale.US)
            Log.d(TAG_TTS, "setLanguage(Locale.US) result code: $langResult")

            if (langResult == TextToSpeech.LANG_MISSING_DATA || langResult == TextToSpeech.LANG_NOT_SUPPORTED) {
                Log.w(TAG_TTS, "Locale.US unsupported ($langResult), trying Locale.getDefault()")
                langResult = tts?.setLanguage(Locale.getDefault())
                Log.d(TAG_TTS, "setLanguage(Locale.getDefault()) result code: $langResult")

                if (langResult == TextToSpeech.LANG_MISSING_DATA || langResult == TextToSpeech.LANG_NOT_SUPPORTED) {
                    Log.w(TAG_TTS, "Locale.getDefault() unsupported ($langResult), trying Locale.ENGLISH")
                    langResult = tts?.setLanguage(Locale.ENGLISH)
                    Log.d(TAG_TTS, "setLanguage(Locale.ENGLISH) result code: $langResult")
                }
            }

            if (langResult != TextToSpeech.LANG_MISSING_DATA && langResult != TextToSpeech.LANG_NOT_SUPPORTED) {
                isTtsReady = true
                val currentLang = try { tts?.voice?.locale } catch (_: Exception) { null }
                Log.d(TAG_TTS, "TTS successfully initialized and ready. Selected language: $currentLang")

                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        Log.d(TAG_TTS, "Utterance START: $utteranceId")
                        mainHandler.post {
                            ui.phase = AssistantPhase.Speaking
                            ui.status = "Responding"
                        }
                    }

                    override fun onDone(utteranceId: String?) {
                        Log.d(TAG_TTS, "Utterance DONE: $utteranceId")
                        mainHandler.post { onReplyFinished() }
                    }

                    override fun onStop(utteranceId: String?, interrupted: Boolean) {
                        Log.d(TAG_TTS, "Utterance STOP: $utteranceId (interrupted=$interrupted)")
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        Log.e(TAG_TTS, "Utterance ERROR: $utteranceId")
                        mainHandler.post { onTtsUtteranceError("Voice output failed") }
                    }

                    override fun onError(utteranceId: String?, errorCode: Int) {
                        Log.e(TAG_TTS, "Utterance ERROR: $utteranceId (errorCode=$errorCode)")
                        mainHandler.post { onTtsUtteranceError("Voice output failed ($errorCode)") }
                    }
                })

                pendingSpeechText?.let { text ->
                    Log.d(TAG_TTS, "Speaking stored pending speech text: \"$text\"")
                    mainHandler.post { speakResponse(text) }
                    pendingSpeechText = null
                }
            } else {
                Log.e(TAG_TTS, "TTS Language not supported (result=$langResult)")
                onTtsUnavailable("Voice output unavailable for this language")
            }
        } else {
            if (!ttsTriedFallbackEngine) {
                val fallback = try {
                    val current = tts?.defaultEngine
                    tts?.engines?.firstOrNull { it.name != current }?.name
                } catch (_: Exception) {
                    null
                }
                if (!fallback.isNullOrBlank()) {
                    ttsTriedFallbackEngine = true
                    Log.w(TAG_TTS, "Default TTS engine failed (status=$status), trying fallback engine $fallback")
                    runCatching { tts?.shutdown() }
                    initTts(fallback)
                    return
                }
            }
            Log.e(TAG_TTS, "TTS Initialization failed (status=$status)")
            onTtsUnavailable("Voice output failed to start")
        }
    }

    private fun onTtsUnavailable(message: String) {
        ttsFailed = true
        mainHandler.post {
            if (pendingSpeechText != null) {
                pendingSpeechText = null
                enterStandby(message)
            }
        }
    }

    private fun startListeningIfPermitted() {
        val permissionGranted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        Log.d(TAG_SESSION, "startListeningIfPermitted - permissionGranted=$permissionGranted, isRequestingPermission=$isRequestingPermission")

        if (permissionGranted) {
            isRequestingPermission = false
            setAction(null)

            if (!isAnyRecognizerAvailable()) {
                showError("Speech recognition isn't available on this device")
                return
            }

            mainHandler.removeCallbacks(autoDismiss)
            mainHandler.removeCallbacks(controlIdle)
            tts?.stop()
            ui.phase = AssistantPhase.Idle
            ui.status = "Activating"
            initSpeechRecognizer()
        } else {
            if (!isRequestingPermission) {
                isRequestingPermission = true
                showError("Microphone access required")
                setAction(PendingAction.RequestMicrophone)
                requestMicrophonePermission()
            } else {
                isRequestingPermission = false
                showError("Microphone access denied")
                setAction(PendingAction.OpenAppSettings)
            }
        }
    }

    private fun onTtsUtteranceError(message: String) {
        if (!ui.visible) {
            enterStandby()
        } else if (controlMode || app.settings.current.continuousConversation ||
            (pendingQuestion != null && pendingQuestion !is Pending.JustLearned)
        ) {
            onReplyFinished()
        } else {
            enterStandby(message)
        }
    }

    /** Called once Zeno has finished (or failed) speaking a reply. */
    private fun onReplyFinished() {
        val settings = app.settings.current
        when {
            !ui.visible -> enterStandby()
            pendingLaunch != null -> enterStandby("Opening…")
            ui.actionLabel != null -> enterStandby("Action needed")
            controlMode -> startListeningIfPermitted()
            pendingQuestion != null && pendingQuestion !is Pending.JustLearned -> startListeningIfPermitted()
            settings.continuousConversation -> startListeningIfPermitted()
            settings.autoDismiss -> {
                enterStandby()
                mainHandler.postDelayed(autoDismiss, AUTO_DISMISS_DELAY_MS)
            }
            else -> enterStandby()
        }
    }

    private fun onCoreTapped() {
        mainHandler.removeCallbacks(autoDismiss)
        when (ui.phase) {
            AssistantPhase.Listening -> speechRecognizer?.stopListening()
            AssistantPhase.Speaking -> {
                tts?.stop()
                enterStandby()
            }
            AssistantPhase.Thinking -> Unit
            AssistantPhase.Idle, AssistantPhase.Error -> {
                ui.transcript = ""
                if (pendingQuestion == null || pendingQuestion is Pending.JustLearned) {
                    pendingQuestion = null
                    ui.response = ""
                    clearTurnUi()
                }
                startListeningIfPermitted()
            }
        }
    }

    private fun onActionTapped() {
        when (val action = pendingAction) {
            PendingAction.RequestMicrophone -> requestMicrophonePermission()
            PendingAction.OpenAppSettings -> openAppSettings()
            is PendingAction.RequestPermissions -> requestPermissions(action.permissions)
            null -> Unit
        }
    }

    private fun setAction(action: PendingAction?) {
        pendingAction = action
        ui.actionLabel = when (action) {
            PendingAction.RequestMicrophone -> "Grant microphone"
            PendingAction.OpenAppSettings -> "Open app settings"
            is PendingAction.RequestPermissions -> when {
                Manifest.permission.READ_CONTACTS in action.permissions -> "Allow contacts access"
                Manifest.permission.CALL_PHONE in action.permissions -> "Allow calling"
                else -> "Grant permission"
            }
            null -> null
        }
    }

    private fun requestPermissions(permissions: List<String>) {
        awaitingPermissions = permissions
        expectingPermissionReturn = true
        hide()
        val intent = Intent(context, MainActivity::class.java).apply {
            action = ACTION_REQUEST_PERMISSIONS
            putExtra(EXTRA_PERMISSIONS, permissions.toTypedArray())
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        launchFromSession(intent, "permission activity")
    }

    private fun showError(message: String) {
        ui.level = 0f
        ui.phase = AssistantPhase.Error
        ui.status = message
    }

    private fun enterStandby(message: String = STATUS_STANDBY) {
        ui.level = 0f
        ui.phase = AssistantPhase.Idle
        ui.status = message
    }

    private fun requestMicrophonePermission() {
        Log.d(TAG_SESSION, "requestMicrophonePermission - hiding session and launching MainActivity")
        expectingPermissionReturn = true
        hide()

        val intent = Intent(context, MainActivity::class.java).apply {
            action = ACTION_REQUEST_RECORD_AUDIO
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        launchFromSession(intent, "permission activity")
    }

    private fun openAppSettings() {
        hide()
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        launchFromSession(intent, "app settings")
    }

    private fun launchFromSession(intent: Intent, what: String) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startAssistantActivity(intent)
            } else {
                context.startActivity(intent)
            }
        } catch (e: Exception) {
            Log.e(TAG_SESSION, "Failed to start $what via startAssistantActivity", e)
            try {
                context.startActivity(intent)
            } catch (ex: Exception) {
                Log.e(TAG_SESSION, "Failed to start $what via context", ex)
                showError("Couldn't open $what")
            }
        }
    }

    private fun isAnyRecognizerAvailable(): Boolean =
        SpeechRecognizer.isRecognitionAvailable(context) || isOnDeviceRecognizerAvailable()

    private fun isOnDeviceRecognizerAvailable(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            SpeechRecognizer.isOnDeviceRecognitionAvailable(context)

    private fun currentLanguage(): String =
        app.settings.current.recognitionLanguage.ifBlank { Locale.getDefault().toLanguageTag() }

    private fun createRecognizer(): SpeechRecognizer {
        val lang = currentLanguage()
        usingOnDeviceRecognizer = app.settings.current.preferOnDevice &&
            failedOnDeviceLang != lang &&
            isOnDeviceRecognizerAvailable()
        ui.onDeviceSpeech = usingOnDeviceRecognizer
        Log.d(TAG_SESSION, "createRecognizer - onDevice=$usingOnDeviceRecognizer lang=$lang")
        return if (usingOnDeviceRecognizer && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        } else {
            SpeechRecognizer.createSpeechRecognizer(context)
        }
    }

    private fun initSpeechRecognizer() {
        recognizerActive = false
        speechRecognizer?.destroy()
        val recognizer = createRecognizer()
        speechRecognizer = recognizer
        // A destroyed recognizer can still deliver late callbacks (e.g. ERROR_SERVER_DISCONNECTED); ignore them.
        fun isCurrent() = speechRecognizer === recognizer
        recognizer.apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    if (!isCurrent()) return
                    retriedDisconnect = false
                    ui.phase = AssistantPhase.Listening
                    ui.status = "Listening"
                }

                override fun onBeginningOfSpeech() {
                    if (!isCurrent()) return
                    ui.status = "Listening"
                }

                override fun onRmsChanged(rmsdB: Float) {
                    if (!isCurrent()) return
                    // Recognizers report roughly -2..10 dB; map to 0..1 for the core visualizer.
                    ui.level = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
                }

                override fun onBufferReceived(buffer: ByteArray?) {}

                override fun onEndOfSpeech() {
                    if (!isCurrent()) return
                    recognizerActive = false
                    ui.level = 0f
                    ui.phase = AssistantPhase.Thinking
                    ui.status = "Processing"
                }

                override fun onError(error: Int) {
                    if (!isCurrent()) {
                        Log.i(TAG_SESSION, "Ignoring error=$error from a replaced recognizer")
                        return
                    }
                    recognizerActive = false
                    Log.w(TAG_SESSION, "Recognizer error=$error onDevice=$usingOnDeviceRecognizer")
                    if (usingOnDeviceRecognizer && error in ON_DEVICE_UNAVAILABLE_ERRORS) {
                        failedOnDeviceLang = currentLanguage()
                        if (SpeechRecognizer.isRecognitionAvailable(context)) {
                            Log.w(TAG_SESSION, "On-device recognizer unavailable, falling back to system recognizer")
                            mainHandler.post { initSpeechRecognizer() }
                        } else {
                            showError("On-device speech recognition isn't available for $failedOnDeviceLang")
                        }
                        return
                    }
                    if (usingOnDeviceRecognizer && error == SpeechRecognizer.ERROR_SERVER_DISCONNECTED && !retriedDisconnect) {
                        Log.w(TAG_SESSION, "On-device recognizer disconnected, retrying once")
                        retriedDisconnect = true
                        mainHandler.post { initSpeechRecognizer() }
                        return
                    }
                    when (error) {
                        SpeechRecognizer.ERROR_NO_MATCH,
                        SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
                            if (controlMode) onControlSilence() else enterStandby("Didn't catch that · tap to retry")
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                            showError("Microphone access required")
                            setAction(PendingAction.RequestMicrophone)
                        }
                        else -> showError(recognizerErrorMessage(error))
                    }
                }

                override fun onResults(results: Bundle?) {
                    if (!isCurrent()) return
                    recognizerActive = false
                    val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val spokenText = matches?.firstOrNull() ?: ""

                    if (spokenText.isNotBlank()) {
                        silentRetries = 0
                        ui.transcript = spokenText
                        runCommand(spokenText)
                    } else if (controlMode) {
                        onControlSilence()
                    } else {
                        enterStandby("Didn't catch that · tap to retry")
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    if (!isCurrent()) return
                    val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val partial = matches?.firstOrNull() ?: ""
                    if (partial.isNotBlank()) {
                        ui.transcript = partial
                    }
                }

                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
        }

        val recognizerIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
            )
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, currentLanguage())
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        }

        recognizerActive = true
        speechRecognizer?.startListening(recognizerIntent)
    }

    private fun speakResponse(text: String) {
        Log.d(
            TAG_TTS,
            "speakResponse called with text=\"$text\", isTtsReady=$isTtsReady, ttsNotNull=${tts != null}"
        )

        if (isTtsReady && tts != null) {
            val params = Bundle().apply {
                putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, AudioManager.STREAM_MUSIC)
            }
            val utteranceId = "M2_RESPONSE_${System.currentTimeMillis()}"
            val settings = app.settings.current
            tts?.setSpeechRate(settings.speechRate)
            tts?.setPitch(settings.speechPitch)

            val result = tts?.speak(text, TextToSpeech.QUEUE_FLUSH, params, utteranceId)
            Log.d(
                TAG_TTS,
                "tts.speak() return code: $result (SUCCESS=${TextToSpeech.SUCCESS}, ERROR=${TextToSpeech.ERROR})"
            )

            if (result == TextToSpeech.ERROR) {
                Log.e(TAG_TTS, "TTS Error: speak() returned ERROR")
                enterStandby("Voice output failed")
            }
        } else if (ttsFailed) {
            enterStandby("Voice output unavailable")
        } else {
            Log.w(TAG_TTS, "TTS engine not ready yet when speakResponse was called. Storing text for playback upon onInit.")
            pendingSpeechText = text
        }
    }

    override fun onHide() {
        super.onHide()
        Log.d(TAG_TTS, "onHide called - cancelling SpeechRecognizer, keeping TextToSpeech active")
        // Going home or opening recents makes Android close assistant windows; bring the bar back.
        val keepingControl = controlMode && SystemClock.uptimeMillis() < expectHideUntil
        if (keepingControl) {
            Log.i(TAG_SESSION, "Hidden by the system mid-action; restoring the control bar")
            mainHandler.postDelayed({ MainVoiceInteractionService.instance?.showControlSession() }, RESHOW_DELAY_MS)
        } else {
            exitControlMode()
        }
        mainHandler.removeCallbacks(autoDismiss)
        mainHandler.removeCallbacks(listenAfterLaunch)
        mainHandler.removeCallbacks(debugPoll)
        pendingLaunch?.let { mainHandler.removeCallbacks(it) }
        pendingLaunch = null
        if (!keepingControl) {
            commandJob?.cancel()
            commandJob = null
            cancelPendingChain()
            if (!expectingPermissionReturn) {
                pendingQuestion = null
                retryAfterPermission = null
                awaitingPermissions = emptyList()
            }
        }
        ui.visible = false
        ui.level = 0f
        ui.phase = AssistantPhase.Idle
        try {
            recognizerActive = false
            speechRecognizer?.cancel()
        } catch (e: Exception) {
            Log.e("MainVoiceSession", "Error cancelling SpeechRecognizer onHide", e)
        }
        host.onHide()
        WakeWord.onSessionHidden()
    }

    override fun onDestroy() {
        super.onDestroy()
        if (ui.visible) WakeWord.onSessionHidden()
        Log.d(TAG_TTS, "onDestroy called - shutting down TextToSpeech and SpeechRecognizer")
        mainHandler.removeCallbacksAndMessages(null)
        scope.cancel()
        stopAndCleanup()
        host.onDestroy()
    }

    private fun stopAndCleanup() {
        try {
            speechRecognizer?.stopListening()
            speechRecognizer?.destroy()
            speechRecognizer = null
        } catch (e: Exception) {
            Log.e("MainVoiceSession", "Error destroying SpeechRecognizer", e)
        }

        try {
            if (tts?.isSpeaking == true) {
                Log.d(TAG_TTS, "TTS is speaking during onDestroy, stopping audio output.")
            }
            tts?.stop()
            tts?.shutdown()
            tts = null
            isTtsReady = false
        } catch (e: Exception) {
            Log.e("MainVoiceSession", "Error shutting down TextToSpeech", e)
        }
    }

    private companion object {
        @SuppressLint("InlinedApi")
        val ON_DEVICE_UNAVAILABLE_ERRORS = setOf(
            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
            SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE,
            SpeechRecognizer.ERROR_CANNOT_CHECK_SUPPORT,
        )

        @SuppressLint("InlinedApi")
        fun recognizerErrorMessage(error: Int): String = when (error) {
            SpeechRecognizer.ERROR_AUDIO -> "Audio recording error"
            SpeechRecognizer.ERROR_CLIENT -> "Recognizer client error"
            SpeechRecognizer.ERROR_NETWORK -> "Network error"
            SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Network timeout"
            SpeechRecognizer.ERROR_SERVER -> "Recognition server error"
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Recognizer busy · try again"
            SpeechRecognizer.ERROR_TOO_MANY_REQUESTS -> "Too many requests · wait a moment"
            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> "Language not supported"
            SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "Language pack unavailable"
            else -> "Recognition error ($error)"
        }
    }
}

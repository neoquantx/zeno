package com.example.privateassistance.wakeword

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.example.privateassistance.system.isMicGranted
import com.example.privateassistance.zeno
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class WakeStatus { Off, Starting, Listening, PausedForZeno, MicBusy, Failed }

data class WakeWordState(
    val status: WakeStatus = WakeStatus.Off,
    val detections: Int = 0,
    /** [SystemClock.elapsedRealtime] of the last detection, 0 if none. */
    val lastDetectionAt: Long = 0L,
    val problem: String? = null,
)

/** Live readings, 12.5 times a second; kept apart from [WakeWordState] so only the meter redraws. */
data class WakeMeter(
    /** Latest wake-word score, 0..1. */
    val score: Float = 0f,
    /** Microphone loudness, 0..1. */
    val level: Float = 0f,
)

/**
 * Process-wide coordinator for "Hey Zeno". The assistant session and the detector share one microphone,
 * so the detector is paused whenever the session is on screen and resumes shortly after it closes.
 */
object WakeWord {

    private val mutableState = MutableStateFlow(WakeWordState())
    val state: StateFlow<WakeWordState> = mutableState.asStateFlow()

    private val mutableMeter = MutableStateFlow(WakeMeter())
    val meter: StateFlow<WakeMeter> = mutableMeter.asStateFlow()

    /** Only worth computing while the wake-word screen is on screen and collecting. */
    internal val meterWatched: Boolean get() = mutableMeter.subscriptionCount.value > 0

    /** While the wake-word screen is open, detections flash there instead of opening Zeno. */
    @Volatile var testing = false

    var sessionOpen = false
        private set

    private val main = Handler(Looper.getMainLooper())
    private val resumeAfterSession = Runnable { WakeWordService.instance?.resume() }

    fun wanted(context: Context): Boolean = context.zeno.settings.current.wakeWordEnabled && isMicGranted(context)

    /**
     * Starts or stops the listening service to match the settings. Android 14 only lets a microphone
     * service start while Zeno is on screen, so this is called from the app, never from the background.
     */
    fun sync(context: Context) {
        if (wanted(context)) {
            WakeWordService.start(context)
        } else {
            WakeWordService.stop(context)
            if (WakeWordService.instance == null) {
                update { it.copy(status = WakeStatus.Off, problem = null) }
            }
        }
    }

    /**
     * Zeno's process came back without the app on screen: after a reboot, or after Funtouch OS killed it.
     * Android usually refuses a microphone service then, in which case a "tap to resume" notification appears.
     */
    fun onProcessStarted(context: Context) {
        val app = context.applicationContext
        main.postDelayed({
            if (wanted(app) && WakeWordService.instance == null) WakeWordService.start(app)
        }, PROCESS_START_DELAY_MS)
    }

    fun onSessionShown() {
        sessionOpen = true
        main.removeCallbacks(resumeAfterSession)
        WakeWordService.instance?.pause()
    }

    fun onSessionHidden() {
        sessionOpen = false
        main.removeCallbacks(resumeAfterSession)
        // The session hides and re-shows itself while it works inside other apps; don't grab the mic in between.
        main.postDelayed(resumeAfterSession, RESUME_AFTER_SESSION_MS)
    }

    internal fun update(transform: (WakeWordState) -> WakeWordState) = mutableState.update(transform)

    internal fun publishMeter(meter: WakeMeter) {
        mutableMeter.value = meter
    }

    internal fun detected() = update {
        it.copy(detections = it.detections + 1, lastDetectionAt = SystemClock.elapsedRealtime())
    }

    private const val RESUME_AFTER_SESSION_MS = 1200L
    /** Lets an app launch that started the process bring the service up the normal way first. */
    private const val PROCESS_START_DELAY_MS = 5000L
}

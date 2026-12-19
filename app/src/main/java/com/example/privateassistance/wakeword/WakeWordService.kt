package com.example.privateassistance.wakeword

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioRecordingConfiguration
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.privateassistance.ACTION_OPEN_WAKE_WORD
import com.example.privateassistance.MainActivity
import com.example.privateassistance.MainVoiceInteractionService
import com.example.privateassistance.R
import com.example.privateassistance.data.WAKE_THRESHOLD_RELAXED
import com.example.privateassistance.wakeword.WakeWordPipeline.Companion.CHUNK_SAMPLES
import com.example.privateassistance.wakeword.WakeWordPipeline.Companion.SAMPLE_RATE
import com.example.privateassistance.zeno
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.log10
import kotlin.math.sqrt

private const val TAG = "ZenoWake"

/**
 * Always-on "Hey Zeno" detector: a microphone foreground service that scores 80 ms chunks on a
 * background thread and opens the assistant session on a detection. Audio is never stored or sent.
 */
class WakeWordService : Service() {

    private val main = Handler(Looper.getMainLooper())
    private val workerLock = Any()
    private var foreground = false
    private var worker: Thread? = null
    @Volatile private var listening = false
    @Volatile private var destroyed = false
    @Volatile private var failed = false
    @Volatile private var record: AudioRecord? = null
    private var recordingCallback: AudioManager.AudioRecordingCallback? = null

    // Touched only by the worker thread while it runs; closed after it has stopped.
    private var models: OnnxWakeModels? = null
    private var pipeline: WakeWordPipeline? = null
    private val trigger = WakeTrigger(threshold = WAKE_THRESHOLD_RELAXED)

    private val debugInjection by lazy { (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0 }
    private val sessionDidNotOpen = Runnable { if (!WakeWord.sessionOpen) resume() }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        WakeWordNotifications.createChannels(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            zeno.settings.update { it.copy(wakeWordEnabled = false) }
            stopSelf()
            return START_NOT_STICKY
        }
        if (!foreground && !enterForeground()) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (WakeWord.sessionOpen) pause() else resume()
        return START_STICKY
    }

    override fun onDestroy() {
        main.removeCallbacks(sessionDidNotOpen)
        stopWorker()
        val toClose = synchronized(workerLock) {
            destroyed = true
            if (worker == null) {
                models.also {
                    models = null
                    pipeline = null
                }
            } else {
                null
            }
        }
        toClose?.let { runCatching { it.close() } }
        val wasListening = foreground
        foreground = false
        if (instance == this) instance = null
        WakeWord.update {
            if (failed && it.status == WakeStatus.Failed) {
                it
            } else {
                it.copy(status = WakeStatus.Off, problem = if (wasListening) null else it.problem)
            }
        }
        super.onDestroy()
    }

    /** Starts capturing unless the assistant session is using the microphone. Main thread. */
    fun resume() {
        main.removeCallbacks(sessionDidNotOpen)
        if (!WakeWord.wanted(this)) {
            stopSelf()
            return
        }
        synchronized(workerLock) {
            if (!foreground || WakeWord.sessionOpen || worker != null || destroyed) return
            listening = true
            failed = false
            WakeWord.update { it.copy(status = WakeStatus.Starting, problem = null) }
            worker = Thread(::listen, "ZenoWakeWord").also { it.start() }
        }
    }

    /** Releases the microphone (synchronously) so the assistant can use it. Main thread. */
    fun pause() {
        stopWorker()
        if (foreground && !failed) WakeWord.update { it.copy(status = WakeStatus.PausedForZeno) }
    }

    private fun enterForeground(): Boolean {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
        return try {
            ServiceCompat.startForeground(this, WakeWordNotifications.LISTENING_ID, WakeWordNotifications.listening(this), type)
            foreground = true
            WakeWordNotifications.cancelResumePrompt(this)
            true
        } catch (e: RuntimeException) {
            // Android only lets a microphone service start while Zeno is on screen (e.g. not after a reboot).
            Log.w(TAG, "Not allowed to listen from the background", e)
            WakeWordNotifications.showResumePrompt(this)
            WakeWord.update { it.copy(problem = "Paused by Android · open Zeno to resume") }
            false
        }
    }

    private fun stopWorker() {
        val thread = synchronized(workerLock) { worker } ?: return
        listening = false
        record?.let { runCatching { it.stop() } }
        thread.join(STOP_TIMEOUT_MS)
        if (!thread.isAlive) {
            synchronized(workerLock) {
                if (worker === thread) worker = null
            }
        } else {
            Log.w(TAG, "Wake-word worker did not stop within ${STOP_TIMEOUT_MS}ms")
        }
    }

    // ---- Worker thread ----

    private fun listen() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
        var rec: AudioRecord? = null
        try {
            val activePipeline = try {
                val existing = synchronized(workerLock) { pipeline }
                existing ?: run {
                    val loadedModels = synchronized(workerLock) { models } ?: OnnxWakeModels.fromAssets(this)
                    val createdPipeline = WakeWordPipeline(loadedModels, WakeWordPipeline.SILENCE_DBFS)
                    val aborted = synchronized(workerLock) {
                        if (destroyed) {
                            true
                        } else {
                            models = loadedModels
                            pipeline = createdPipeline
                            false
                        }
                    }
                    if (aborted) {
                        runCatching { loadedModels.close() }
                        return
                    }
                    createdPipeline
                }
            } catch (e: Exception) {
                Log.e(TAG, "Wake word model failed to load", e)
                fail("The wake word model couldn't be loaded")
                return
            }
            activePipeline.reset()
            trigger.reset()
            val opened = openMicrophone() ?: run {
                fail("The microphone couldn't be opened")
                return
            }
            rec = opened
            record = opened
            var injected: ShortArray? = null
            var injectedAt = 0
            opened.startRecording()
            if (opened.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                fail("Another app is holding the microphone")
                return
            }
            watchSilencing(opened)
            WakeWord.update { it.copy(status = WakeStatus.Listening, problem = null) }
            Log.i(TAG, "Listening for \"Hey Zeno\"")
            val chunk = ShortArray(CHUNK_SAMPLES)
            var chunks = 0L
            val levelLog = if (debugInjection) ArrayList<Float>(125) else null
            var gatedLog = 0
            while (listening) {
                if (!readFully(opened, chunk)) {
                    if (listening) fail("Microphone stream stopped")
                    break
                }
                if (debugInjection && injected == null && chunks++ % DEBUG_POLL_CHUNKS == 0L) {
                    injected = takeDebugAudio()?.also {
                        injectedAt = 0
                        activePipeline.reset()
                        Log.i(TAG, "Debug: scoring ${it.size / CHUNK_SAMPLES} injected chunks")
                    }
                }
                val replay = injected
                if (replay != null) {
                    replay.copyInto(chunk, 0, injectedAt, injectedAt + CHUNK_SAMPLES)
                    injectedAt += CHUNK_SAMPLES
                    if (injectedAt + CHUNK_SAMPLES > replay.size) injected = null
                }
                trigger.threshold = zeno.settings.current.wakeWordThreshold
                val score = activePipeline.process(chunk)
                if (levelLog != null) {
                    levelLog += WakeWordPipeline.chunkDbfs(chunk)
                    if (!activePipeline.lastScored) gatedLog++
                    if (levelLog.size == 125) {
                        val q = levelLog.sorted()
                        Log.i(TAG, "LEVELS p5 %.1f p25 %.1f p50 %.1f p75 %.1f p90 %.1f max %.1f skipped %d/125".format(q[6], q[31], q[62], q[93], q[112], q[124], gatedLog))
                        levelLog.clear()
                        gatedLog = 0
                    }
                }
                if (replay != null) Log.i(TAG, "Debug chunk ${injectedAt / CHUNK_SAMPLES - 1} score $score")
                if (WakeWord.meterWatched) WakeWord.publishMeter(WakeMeter(score, loudness(chunk)))
                if (trigger.offer(score, SystemClock.elapsedRealtime())) {
                    val opensZeno = !WakeWord.testing
                    Log.i(TAG, "Heard \"Hey Zeno\" (score $score)${if (opensZeno) "" else " · test screen"}")
                    // Free the microphone before Zeno's speech recognizer asks for it.
                    if (opensZeno) listening = false
                    main.post { onDetected(opensZeno) }
                }
            }
        } catch (e: RuntimeException) {
            Log.e(TAG, "Listening failed", e)
            fail("Listening stopped unexpectedly")
        } finally {
            unwatchSilencing()
            record = null
            rec?.let {
                runCatching { it.stop() }
                runCatching { it.release() }
            }
            val toClose = synchronized(workerLock) {
                if (worker === Thread.currentThread()) worker = null
                if (destroyed) {
                    models.also {
                        models = null
                        pipeline = null
                    }
                } else {
                    null
                }
            }
            toClose?.let { runCatching { it.close() } }
        }
    }

    private fun onDetected(opensZeno: Boolean) {
        WakeWord.detected()
        if (!opensZeno) return
        stopWorker()
        val assistant = MainVoiceInteractionService.instance
        if (assistant == null) {
            WakeWord.update { it.copy(problem = "Heard you, but Zeno isn't the default assistant") }
            resume()
            return
        }
        WakeWord.update { it.copy(status = WakeStatus.PausedForZeno) }
        assistant.showAssistantSession()
        main.postDelayed(sessionDidNotOpen, SESSION_OPEN_TIMEOUT_MS)
    }

    private fun openMicrophone(): AudioRecord? {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            return null
        }
        val minBuffer = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minBuffer <= 0) return null
        val rec = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            maxOf(minBuffer, CHUNK_SAMPLES * 2 * BUFFERED_CHUNKS),
        )
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            return null
        }
        return rec
    }

    private fun readFully(rec: AudioRecord, chunk: ShortArray): Boolean {
        var filled = 0
        while (filled < chunk.size) {
            if (!listening) return false
            val n = rec.read(chunk, filled, chunk.size - filled)
            if (n <= 0) return false
            filled += n
        }
        return true
    }

    /** Shows "mic busy" while Android silences Zeno because another app (a call, a recorder) has the mic. */
    private fun watchSilencing(rec: AudioRecord) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val session = rec.audioSessionId
        val callback = object : AudioManager.AudioRecordingCallback() {
            override fun onRecordingConfigChanged(configs: List<AudioRecordingConfiguration>) {
                val mine = configs.firstOrNull { it.clientAudioSessionId == session } ?: return
                val status = if (mine.isClientSilenced) WakeStatus.MicBusy else WakeStatus.Listening
                WakeWord.update { s ->
                    if (s.status == WakeStatus.Listening || s.status == WakeStatus.MicBusy) s.copy(status = status) else s
                }
            }
        }
        getSystemService(AudioManager::class.java).registerAudioRecordingCallback(callback, main)
        recordingCallback = callback
    }

    private fun unwatchSilencing() {
        recordingCallback?.let { getSystemService(AudioManager::class.java).unregisterAudioRecordingCallback(it) }
        recordingCallback = null
    }

    private fun fail(message: String) {
        failed = true
        listening = false
        WakeWord.update { it.copy(status = WakeStatus.Failed, problem = message) }
        main.post { if (!destroyed) stopSelf() }
    }

    /**
     * Debug builds only: `adb shell run-as <pkg>` can drop 16 kHz mono s16le audio into
     * files/debug_wake.pcm; it is scored in place of the microphone, logging every chunk's score.
     */
    private fun takeDebugAudio(): ShortArray? {
        val file = File(filesDir, DEBUG_AUDIO_FILE)
        if (!file.exists()) return null
        val bytes = file.readBytes()
        file.delete()
        val shorts = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        return ShortArray(shorts.remaining()).also { shorts.get(it) }.takeIf { it.size >= CHUNK_SAMPLES }
    }

    companion object {
        const val ACTION_STOP = "com.example.privateassistance.wakeword.STOP"
        private const val STOP_TIMEOUT_MS = 1000L
        /** If the session hasn't appeared by then, go back to listening. */
        private const val SESSION_OPEN_TIMEOUT_MS = 4000L
        /** 2 s: when sound follows silence, the skipped model work is caught up in one burst without losing audio. */
        private const val BUFFERED_CHUNKS = 25
        private const val DEBUG_POLL_CHUNKS = 12L
        private const val DEBUG_AUDIO_FILE = "debug_wake.pcm"

        @Volatile var instance: WakeWordService? = null
            private set

        fun start(context: Context) {
            val running = instance
            if (running != null && running.foreground) {
                running.resume()
                return
            }
            try {
                ContextCompat.startForegroundService(context, Intent(context, WakeWordService::class.java))
            } catch (e: IllegalStateException) {
                // ForegroundServiceStartNotAllowedException: Zeno isn't on screen.
                Log.w(TAG, "Not allowed to start listening now", e)
                WakeWordNotifications.showResumePrompt(context)
            }
        }

        fun stop(context: Context) {
            if (instance != null) context.stopService(Intent(context, WakeWordService::class.java))
        }

        /** Mic loudness of one chunk on a 0..1 scale (-60 dBFS .. 0 dBFS). */
        fun loudness(chunk: ShortArray): Float {
            var sum = 0.0
            for (s in chunk) sum += s.toDouble() * s
            val rms = sqrt(sum / chunk.size)
            val db = 20 * log10((rms / Short.MAX_VALUE).coerceAtLeast(1e-6))
            return ((db + 60) / 60).toFloat().coerceIn(0f, 1f)
        }
    }
}

internal object WakeWordNotifications {
    const val LISTENING_ID = 4101
    private const val RESUME_ID = 4102
    private const val CHANNEL_LISTENING = "wake_word"
    private const val CHANNEL_RESUME = "wake_word_resume"

    fun createChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_LISTENING, "\"Hey Zeno\" listening", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Shown while Zeno listens for its wake word"
                setShowBadge(false)
            },
        )
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_RESUME, "\"Hey Zeno\" paused", NotificationManager.IMPORTANCE_LOW).apply {
                description = "When Android stops the wake word, tap to turn it back on"
                setShowBadge(false)
            },
        )
    }

    fun listening(context: Context): Notification =
        NotificationCompat.Builder(context, CHANNEL_LISTENING)
            .setSmallIcon(R.drawable.ic_stat_zeno)
            .setContentTitle("Zeno is listening for \"Hey Zeno\"")
            .setContentText("On this phone only · nothing is recorded")
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openWakeWordScreen(context))
            .addAction(
                0,
                "Stop",
                PendingIntent.getService(
                    context,
                    0,
                    Intent(context, WakeWordService::class.java).setAction(WakeWordService.ACTION_STOP),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            )
            .build()

    fun showResumePrompt(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        createChannels(context)
        val notification = NotificationCompat.Builder(context, CHANNEL_RESUME)
            .setSmallIcon(R.drawable.ic_stat_zeno)
            .setContentTitle("\"Hey Zeno\" is paused")
            .setContentText("Android stopped it in the background · tap to turn it back on")
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openWakeWordScreen(context))
            .build()
        NotificationManagerCompat.from(context).notify(RESUME_ID, notification)
    }

    fun cancelResumePrompt(context: Context) = NotificationManagerCompat.from(context).cancel(RESUME_ID)

    private fun openWakeWordScreen(context: Context): PendingIntent = PendingIntent.getActivity(
        context,
        0,
        Intent(context, MainActivity::class.java)
            .setAction(ACTION_OPEN_WAKE_WORD)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}

package com.example.privateassistance.ui.settings

import android.content.Context
import android.media.AudioAttributes
import android.speech.tts.TextToSpeech
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import java.util.Locale

/** Short-lived TTS used only to audition voice settings on the Settings screen. */
class VoicePreview(context: Context) {
    private var ready = false
    private var pending: Triple<String, Float, Float>? = null
    private val tts: TextToSpeech = TextToSpeech(context.applicationContext) { status ->
        ready = status == TextToSpeech.SUCCESS
        if (ready) {
            tts.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            var result = tts.setLanguage(Locale.US)
            if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                result = tts.setLanguage(Locale.getDefault())
            }
            if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                tts.setLanguage(Locale.ENGLISH)
            }
            pending?.let { (text, rate, pitch) ->
                pending = null
                speak(text, rate, pitch)
            }
        }
    }

    fun speak(text: String, rate: Float, pitch: Float) {
        if (!ready) {
            pending = Triple(text, rate, pitch)
            return
        }
        tts.setSpeechRate(rate)
        tts.setPitch(pitch)
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "zeno-preview")
    }

    fun shutdown() {
        pending = null
        tts.stop()
        tts.shutdown()
    }
}

@Composable
fun rememberVoicePreview(): VoicePreview {
    val context = LocalContext.current
    val preview = remember { VoicePreview(context) }
    DisposableEffect(preview) { onDispose { preview.shutdown() } }
    return preview
}


package com.astra.assistant

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import java.util.Locale

@Composable
fun AstraVoiceController(
    enabled: Boolean,
    onPhrase: (String) -> Unit,
    onStatus: (String) -> Unit
) {
    val context = LocalContext.current

    val handler = remember {
        Handler(Looper.getMainLooper())
    }

    val recognizer = remember {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            null
        } else {
            try {
                // Use Android's configured recognition service. Forcing the
                // on-device recognizer can fail when its language pack is absent.
                SpeechRecognizer.createSpeechRecognizer(context)
            } catch (_: Exception) {
                null
            }
        }
    }

    val recognitionIntent = remember {
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
            )
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE,
                Locale.UK.toLanguageTag()
            )
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE,
                Locale.UK.toLanguageTag()
            )
            putExtra(
                RecognizerIntent.EXTRA_PARTIAL_RESULTS,
                true
            )
            putExtra(
                RecognizerIntent.EXTRA_MAX_RESULTS,
                1
            )
        }
    }

    DisposableEffect(recognizer) {
        if (recognizer == null) {
            onStatus("Speech recognition is unavailable.")
        }

        onDispose {
            handler.removeCallbacksAndMessages(null)
            recognizer?.destroy()
        }
    }

    LaunchedEffect(enabled, recognizer) {
        if (recognizer == null) {
            onStatus("Speech recognition is unavailable.")
            return@LaunchedEffect
        }

        if (!enabled) {
            handler.removeCallbacksAndMessages(null)
            recognizer.cancel()
            onStatus("Microphone is off.")
            return@LaunchedEffect
        }

        var active = true

        fun restartListening(delayMillis: Long = 450L) {
            handler.removeCallbacksAndMessages(null)

            handler.postDelayed({
                if (active) {
                    try {
                        recognizer.startListening(recognitionIntent)
                    } catch (_: Exception) {
                        onStatus("Restarting voice recognition...")
                    }
                }
            }, delayMillis)
        }

        val listener = object : RecognitionListener {

            override fun onReadyForSpeech(params: android.os.Bundle?) {
                onStatus("Listening. Ask me anything.")
            }

            override fun onBeginningOfSpeech() {
                onStatus("Hearing you...")
            }

            override fun onRmsChanged(rmsdB: Float) {}

            override fun onBufferReceived(buffer: ByteArray?) {}

            override fun onEndOfSpeech() {
                onStatus("Processing what you said...")
            }

            override fun onError(error: Int) {
                if (!active) return

                when (error) {
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                        onStatus("Microphone permission is required.")
                    }

                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> {
                        restartListening(1000L)
                    }

                    SpeechRecognizer.ERROR_CLIENT -> {
                        restartListening(1000L)
                    }

                    SpeechRecognizer.ERROR_NO_MATCH,
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> {
                        onStatus("I didn't catch that. Please speak again.")
                        restartListening(500L)
                    }

                    SpeechRecognizer.ERROR_NETWORK,
                    SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> {
                        onStatus("Speech service network problem. Retrying...")
                        restartListening(1200L)
                    }

                    else -> {
                        onStatus("Speech recognition error ($error). Retrying...")
                        restartListening(900L)
                    }
                }
            }

            override fun onResults(results: android.os.Bundle?) {
                if (!active) return

                val phrase = results
                    ?.getStringArrayList(
                        SpeechRecognizer.RESULTS_RECOGNITION
                    )
                    ?.firstOrNull()
                    .orEmpty()

                if (phrase.isNotBlank()) {
                    onPhrase(phrase)
                }

                restartListening()
            }

            override fun onPartialResults(
                partialResults: android.os.Bundle?
            ) {}

            override fun onEvent(
                eventType: Int,
                params: android.os.Bundle?
            ) {}
        }

        recognizer.setRecognitionListener(listener)

        onStatus("Starting voice recognition...")
        restartListening(250L)

        try {
            kotlinx.coroutines.awaitCancellation()
        } finally {
            active = false
            handler.removeCallbacksAndMessages(null)
            recognizer.cancel()
        }
    }
}

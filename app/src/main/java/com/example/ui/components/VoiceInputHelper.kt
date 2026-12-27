package com.example.ui.components

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import java.util.Locale

class VoiceInputController(
    val startOrStop: () -> Unit,
    val stop: () -> Unit
)

@Composable
fun rememberVoiceInputController(
    isListening: Boolean,
    onListeningChanged: (Boolean) -> Unit,
    onResult: (String) -> Unit,
    onStatusMessage: (String?) -> Unit,
    listeningPrompt: String = "Listening… say the player's name out loud",
    emptyPrompt: String = "Didn't catch that. Tap the mic and try again.",
    onPartialResult: ((String) -> Unit)? = null
): VoiceInputController {
    val context = LocalContext.current
    val currentListening by rememberUpdatedState(isListening)
    val currentOnListeningChanged by rememberUpdatedState(onListeningChanged)
    val currentOnResult by rememberUpdatedState(onResult)
    val currentOnPartialResult by rememberUpdatedState(onPartialResult)
    val currentOnStatus by rememberUpdatedState(onStatusMessage)
    val currentListeningPrompt by rememberUpdatedState(listeningPrompt)
    val currentEmptyPrompt by rememberUpdatedState(emptyPrompt)

    val speechRecognizer = remember(context) {
        if (SpeechRecognizer.isRecognitionAvailable(context)) {
            SpeechRecognizer.createSpeechRecognizer(context)
        } else {
            null
        }
    }

    val startRecognition = remember(speechRecognizer, context) {
        {
            if (speechRecognizer == null) {
                currentOnListeningChanged(false)
                currentOnStatus("Voice input is unavailable on this device. Please type instead.")
            } else {
                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(
                        RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                        RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                    )
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                }
                // Cancel any lingering session so back-to-back taps never hit ERROR_RECOGNIZER_BUSY
                runCatching { speechRecognizer.cancel() }
                currentOnStatus(currentListeningPrompt)
                currentOnListeningChanged(true)
                try {
                    speechRecognizer.startListening(intent)
                } catch (_: Exception) {
                    currentOnListeningChanged(false)
                    currentOnStatus("Could not start microphone. Please try again or type instead.")
                }
            }
        }
    }

    DisposableEffect(speechRecognizer) {
        speechRecognizer?.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                currentOnListeningChanged(true)
                currentOnStatus(currentListeningPrompt)
            }

            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit

            override fun onEndOfSpeech() {
                currentOnListeningChanged(false)
            }

            override fun onError(error: Int) {
                currentOnListeningChanged(false)
                val msg = when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH,
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> currentEmptyPrompt
                    SpeechRecognizer.ERROR_AUDIO -> "Audio recording error. Try typing instead."
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission is required for voice input."
                    SpeechRecognizer.ERROR_NETWORK,
                    SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Network needed for speech recognition."
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Mic was busy — tap once more to speak."
                    SpeechRecognizer.ERROR_CLIENT -> null
                    else -> "Voice input stopped. Tap mic to retry or type below."
                }
                currentOnStatus(msg)
            }

            override fun onResults(results: Bundle?) {
                currentOnListeningChanged(false)
                val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                val best = matches?.firstOrNull()?.trim().orEmpty()
                if (best.isNotBlank()) {
                    currentOnStatus("Heard: \"$best\"")
                    currentOnResult(best)
                } else {
                    currentOnStatus(currentEmptyPrompt)
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {
                val partial = partialResults
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    ?.trim()
                if (!partial.isNullOrBlank()) {
                    currentOnStatus("Hearing: \"$partial\"…")
                    currentOnPartialResult?.invoke(partial)
                }
            }

            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })

        onDispose {
            runCatching { speechRecognizer?.cancel() }
            runCatching { speechRecognizer?.destroy() }
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            startRecognition()
        } else {
            currentOnListeningChanged(false)
            currentOnStatus("Microphone permission denied. You can still type instead.")
        }
    }

    return remember(speechRecognizer, context, permissionLauncher) {
        VoiceInputController(
            startOrStop = {
                if (currentListening) {
                    runCatching { speechRecognizer?.stopListening() }
                    currentOnListeningChanged(false)
                } else {
                    val hasPermission = ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.RECORD_AUDIO
                    ) == PackageManager.PERMISSION_GRANTED
                    if (hasPermission) {
                        startRecognition()
                    } else {
                        permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    }
                }
            },
            stop = {
                runCatching { speechRecognizer?.cancel() }
                currentOnListeningChanged(false)
            }
        )
    }
}

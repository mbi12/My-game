package com.seedzero.ai.voice

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.util.Locale

/** Uses only Android's on-device recognition service. It never falls back to online speech. */
class OfflineSpeechInput(
    private val context: Context,
    private val onPartial: (String) -> Unit,
    private val onResult: (String) -> Unit,
    private val onStatus: (String) -> Unit,
    private val onStopped: () -> Unit
) : RecognitionListener {
    private var recognizer: SpeechRecognizer? = null

    fun isAvailable(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
        SpeechRecognizer.isOnDeviceRecognitionAvailable(context)

    fun start(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            onStatus("On-device speech recognition requires Android 12 or newer. NOVA will not use online speech recognition.")
            return false
        }
        if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) {
            onStatus("Android reports no installed on-device speech recognizer. Voice input is unavailable; no online fallback was used.")
            return false
        }
        return try {
            recognizer?.destroy()
            recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(context).apply { setRecognitionListener(this@OfflineSpeechInput) }
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, Locale.getDefault().toLanguageTag())
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            }
            onStatus("Listening with Android's on-device speech recognizer. NOVA does not save audio.")
            recognizer?.startListening(intent)
            true
        } catch (_: SecurityException) {
            destroyRecognizer()
            onStatus("Android denied microphone access.")
            onStopped()
            false
        } catch (error: Exception) {
            destroyRecognizer()
            onStatus(error.message ?: "Could not start the on-device speech recognizer.")
            onStopped()
            false
        }
    }

    fun stop() {
        try { recognizer?.stopListening() } catch (_: Exception) { onStatus("Speech input stopped."); onStopped() }
    }

    fun cancel() {
        try { recognizer?.cancel() } catch (_: Exception) { }
        destroyRecognizer()
        onStatus("Speech input cancelled.")
        onStopped()
    }

    fun release() = destroyRecognizer().also { onStopped() }

    private fun destroyRecognizer() {
        try { recognizer?.destroy() } catch (_: Exception) { }
        recognizer = null
    }

    override fun onReadyForSpeech(params: Bundle?) { onStatus("Listening on device…") }
    override fun onBeginningOfSpeech() { }
    override fun onRmsChanged(rmsdB: Float) { }
    override fun onBufferReceived(buffer: ByteArray?) { }
    override fun onEndOfSpeech() { onStatus("Processing speech on device…") }
    override fun onError(error: Int) {
        val message = when (error) {
            SpeechRecognizer.ERROR_AUDIO -> "Microphone input failed."
            SpeechRecognizer.ERROR_CLIENT -> "Speech recognition was cancelled."
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission is required."
            SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "The on-device recognizer is unavailable. NOVA did not fall back to network speech."
            SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No speech was recognized. Try again."
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "The recognizer is busy. Try again in a moment."
            SpeechRecognizer.ERROR_SERVER -> "The on-device recognizer returned an error."
            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "This language is not available for on-device recognition."
            else -> "On-device speech recognition stopped (code $error)."
        }
        onStatus(message)
        destroyRecognizer()
        onStopped()
    }
    override fun onResults(results: Bundle?) {
        val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
        if (text.isNotBlank()) {
            onResult(text)
            onStatus("Speech recognized on device. Review the text before sending.")
        } else onStatus("No speech was recognized. Try again.")
        destroyRecognizer()
        onStopped()
    }
    override fun onPartialResults(partialResults: Bundle?) {
        partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let(onPartial)
    }
    override fun onEvent(eventType: Int, params: Bundle?) { }
}

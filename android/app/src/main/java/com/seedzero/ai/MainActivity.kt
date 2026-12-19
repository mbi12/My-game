package com.seedzero.ai

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import com.seedzero.ai.ui.NovaApp
import com.seedzero.ai.voice.OfflineSpeechInput
import java.util.Locale

class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()
    private val speechText = mutableStateOf("")
    private val speechStatus = mutableStateOf("")
    private var speechInput: OfflineSpeechInput? = null
    private var speechListening = mutableStateOf(false)
    private var textToSpeech: TextToSpeech? = null
    private var ttsReady = false
    private val speechOutputState = mutableStateOf(false)
    private var localVoice: Voice? = null

    private val modelPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importModel(uri)
    }
    private val documentPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importTextDocument(uri)
    }
    private val legacyPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.previewLegacyImport(uri)
    }
    private val devicePermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        viewModel.grantActionPermissionResult(granted)
    }
    private val microphonePermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startOfflineSpeech() else speechStatus.value = "Microphone permission was denied. Voice input was not started."
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = false
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        window.navigationBarColor = android.graphics.Color.TRANSPARENT
        initializeSpeechOutput()
        setContent {
            NovaApp(
                viewModel = viewModel,
                onPickModel = { modelPicker.launch(arrayOf("application/octet-stream", "application/vnd.gguf", "application/*", "*/*")) },
                onPickDocument = { documentPicker.launch(arrayOf("text/*", "application/json", "application/*+json")) },
                onPickLegacy = { legacyPicker.launch(arrayOf("application/json", "text/*", "*/*")) },
                onRequestDevicePermission = { permission -> devicePermission.launch(permission) },
                speechText = speechText.value,
                speechStatus = speechStatus.value,
                speechListening = speechListening.value,
                onToggleSpeech = { toggleOfflineSpeech() },
                onConsumeSpeech = { speechText.value = "" },
                onSpeak = { speakLatest(it) },
                onStopSpeaking = { stopSpeaking() },
                speechOutputAvailable = speechOutputState.value
            )
        }
    }

    private fun initializeSpeechOutput() {
        textToSpeech = TextToSpeech(applicationContext) { status ->
            val tts = textToSpeech
            if (status != TextToSpeech.SUCCESS || tts == null) {
                ttsReady = false
                speechOutputState.value = false
                return@TextToSpeech
            }
            try {
                val language = Locale.getDefault().language
                val selected = tts.voices.orEmpty()
                    .filterNot { it.isNetworkConnectionRequired }
                    .firstOrNull { it.locale.language == language }
                    ?: tts.voices.orEmpty().firstOrNull { !it.isNetworkConnectionRequired && it.locale.language == "en" }
                    ?: tts.voices.orEmpty().firstOrNull { !it.isNetworkConnectionRequired }
                if (selected != null) {
                    localVoice = selected
                    tts.voice = selected
                    tts.language = selected.locale
                    ttsReady = true
                    speechOutputState.value = true
                } else {
                    ttsReady = false
                    speechOutputState.value = false
                }
            } catch (_: Exception) {
                ttsReady = false
                speechOutputState.value = false
            }
        }
    }

    private fun speakLatest(text: String) {
        val output = textToSpeech
        if (!ttsReady || localVoice?.isNetworkConnectionRequired != false || output == null) {
            Toast.makeText(this, "No installed offline speech voice is available. No online voice was used.", Toast.LENGTH_LONG).show()
            return
        }
        val clean = text.trim().take(4_000)
        if (clean.isNotBlank()) output.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "nova-local-reply")
    }

    private fun stopSpeaking() { textToSpeech?.stop() }

    private fun toggleOfflineSpeech() {
        if (speechListening.value) {
            speechInput?.stop()
            speechListening.value = false
            return
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || !SpeechRecognizer.isOnDeviceRecognitionAvailable(this)) {
            speechStatus.value = "Android does not report an installed on-device speech recognizer. NOVA will not use online speech recognition."
            Toast.makeText(this, speechStatus.value, Toast.LENGTH_LONG).show()
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        startOfflineSpeech()
    }

    private fun startOfflineSpeech() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || !SpeechRecognizer.isOnDeviceRecognitionAvailable(this)) {
            speechStatus.value = "On-device speech recognition is unavailable. No network fallback was used."
            return
        }
        if (speechInput == null) {
            speechInput = OfflineSpeechInput(
                context = this,
                onPartial = { text -> runOnUiThread { speechText.value = text } },
                onResult = { text -> runOnUiThread { speechText.value = text; speechListening.value = false } },
                onStatus = { message -> runOnUiThread { speechStatus.value = message } }
            )
        }
        speechListening.value = speechInput?.start() == true
    }

    override fun onResume() {
        super.onResume()
        viewModel.onHostResumed()
    }

    override fun onPause() {
        viewModel.onHostBackgrounded()
        if (speechListening.value) {
            speechInput?.cancel()
            speechListening.value = false
        }
        super.onPause()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level == android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
            level == android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ||
            level >= android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) {
            viewModel.onMemoryPressure(level)
        }
    }

    override fun onDestroy() {
        speechInput?.release()
        textToSpeech?.stop()
        textToSpeech?.shutdown()
        speechInput = null
        textToSpeech = null
        super.onDestroy()
    }
}

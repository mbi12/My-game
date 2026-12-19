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
import androidx.lifecycle.lifecycleScope
import com.seedzero.ai.ui.NovaApp
import com.seedzero.ai.voice.OfflineSpeechInput
import com.seedzero.ai.voice.VoskSpeechInput
import java.io.File
import java.util.Locale
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()
    private val speechText = mutableStateOf("")
    private val speechStatus = mutableStateOf("")
    private var speechInput: OfflineSpeechInput? = null
    private var voskSpeechInput: VoskSpeechInput? = null
    private var speechStartJob: Job? = null
    private var speechRequestId = 0L
    private var activeVoskSessionId: Long? = null
    private var voskStartInProgressSessionId: Long? = null
    private var voskFinalTranscript = ""
    private var pendingSpeechPermission = SpeechPermissionRequest.NONE
    private var pushToTalkHeld = false
    private var speechListening = mutableStateOf(false)
    private var textToSpeech: TextToSpeech? = null
    private var ttsReady = false
    private val speechOutputState = mutableStateOf(false)
    private var localVoice: Voice? = null
    private enum class SpeechPermissionRequest { NONE, TAP, HOLD }

    private val modelPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importModel(uri)
    }
    private val documentPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importTextDocument(uri)
    }
    private val folderPicker = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) viewModel.authorizeFolder(uri)
    }
    private val speechModelPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importOfflineSpeechModel(uri)
    }
    private val legacyPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.previewLegacyImport(uri)
    }
    private val devicePermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        viewModel.grantActionPermissionResult(granted)
    }
    private val microphonePermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val requested = pendingSpeechPermission
        pendingSpeechPermission = SpeechPermissionRequest.NONE
        if (!granted) {
            if (requested == SpeechPermissionRequest.HOLD) pushToTalkHeld = false
            speechListening.value = false
            speechStatus.value = "Microphone permission was denied. Voice input was not started."
        } else when (requested) {
            SpeechPermissionRequest.TAP -> if (viewModel.state.value.settings.speechEnabled) startOfflineSpeech()
            SpeechPermissionRequest.HOLD -> {
                pushToTalkHeld = false
                speechStatus.value = "Microphone permission granted. Press and hold Mic again to start voice input."
            }
            SpeechPermissionRequest.NONE -> Unit
        }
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
                onPickFolder = { folderPicker.launch(null) },
                onPickLegacy = { legacyPicker.launch(arrayOf("application/json", "text/*", "*/*")) },
                onPickSpeechModel = { speechModelPicker.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream", "*/*")) },
                onRequestDevicePermission = { permission -> devicePermission.launch(permission) },
                speechText = speechText.value,
                speechStatus = speechStatus.value,
                speechListening = speechListening.value,
                onToggleSpeech = { toggleOfflineSpeech() },
                onStartSpeechHold = { beginSpeechHold() },
                onStopSpeechHold = { endSpeechHold() },
                onCancelSpeech = { cancelOfflineSpeech() },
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
        if (speechListening.value) stopOfflineSpeech() else {
            pushToTalkHeld = false
            requestOfflineSpeech(SpeechPermissionRequest.TAP)
        }
    }

    private fun beginSpeechHold() {
        pushToTalkHeld = true
        if (!speechListening.value) requestOfflineSpeech(SpeechPermissionRequest.HOLD)
    }

    private fun endSpeechHold() {
        pushToTalkHeld = false
        if (pendingSpeechPermission == SpeechPermissionRequest.HOLD) {
            pendingSpeechPermission = SpeechPermissionRequest.NONE
            return
        }
        if (speechListening.value) stopOfflineSpeech()
    }

    private fun requestOfflineSpeech(request: SpeechPermissionRequest) {
        val currentState = viewModel.state.value
        if (!currentState.settings.speechEnabled) {
            speechStatus.value = "Enable Voice features in Settings before using the microphone."
            return
        }
        if (currentState.speechModelInUse || voskStartInProgressSessionId != null) {
            speechStatus.value = "A previous Vosk session is still loading or stopping. Wait before starting another speech recognizer."
            return
        }
        if (currentState.settings.speechBackend != "android" &&
            (currentState.importingSpeechModel || currentState.deletingSpeechModel)) {
            speechStatus.value = "Wait for the local Vosk model operation to finish before requesting Vosk recognition."
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            pendingSpeechPermission = request
            microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        startOfflineSpeech()
    }

    private fun startOfflineSpeech() {
        val currentState = viewModel.state.value
        if (!currentState.settings.speechEnabled) return
        if (currentState.speechModelInUse || voskStartInProgressSessionId != null) {
            speechListening.value = false
            speechStatus.value = "A previous Vosk session is still loading or stopping. Wait before starting another speech recognizer."
            return
        }
        val preference = currentState.settings.speechBackend
        if (preference != "android" && (currentState.importingSpeechModel || currentState.deletingSpeechModel)) {
            speechListening.value = false
            speechStatus.value = "Wait for the local Vosk model operation to finish before starting Vosk recognition."
            return
        }
        val modelPath = if (preference == "android") null else viewModel.offlineSpeechModelPath()
        val useVosk = preference == "vosk" || (preference == "auto" && modelPath != null)
        if (useVosk) {
            if (modelPath == null) {
                speechListening.value = false
                speechStatus.value = "Vosk mode is selected but no valid local Vosk model is imported. Choose Settings → Import Vosk model ZIP."
                return
            }
            startVoskSpeech(File(modelPath))
            return
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || !SpeechRecognizer.isOnDeviceRecognitionAvailable(this)) {
            speechListening.value = false
            speechStatus.value = if (preference == "android") {
                "Android's on-device recognizer is unavailable on this device. No Vosk or network fallback was used."
            } else {
                "No imported Vosk model or installed Android on-device recognizer is available. Import a local Vosk model; NOVA will not use network speech."
            }
            return
        }

        val sessionId = ++speechRequestId
        speechStartJob?.cancel()
        speechStartJob = null
        voskSpeechInput?.cancel()
        voskSpeechInput = null
        speechText.value = ""
        speechListening.value = false
        speechInput?.release()
        val input = OfflineSpeechInput(
            context = this,
            onPartial = { text -> runOnUiThread { if (sessionId == speechRequestId) speechText.value = text.take(8_000) } },
            onResult = { text -> runOnUiThread { if (sessionId == speechRequestId) speechText.value = text.take(8_000) } },
            onStatus = { message -> runOnUiThread { if (sessionId == speechRequestId) speechStatus.value = message } },
            onStopped = { runOnUiThread { if (sessionId == speechRequestId) speechListening.value = false } }
        )
        speechInput = input
        speechListening.value = input.start()
    }

    private fun startVoskSpeech(modelDirectory: File) {
        if (viewModel.state.value.speechModelInUse || voskStartInProgressSessionId != null) {
            speechListening.value = false
            speechStatus.value = "A previous Vosk session is still loading or stopping. Wait a moment, then try again."
            return
        }
        val sessionId = ++speechRequestId
        speechStartJob = null
        voskSpeechInput?.cancel()
        voskSpeechInput = null
        speechText.value = ""
        voskFinalTranscript = ""
        speechInput?.release()
        speechInput = null
        speechListening.value = true
        activeVoskSessionId = sessionId
        voskStartInProgressSessionId = sessionId
        viewModel.setSpeechModelInUse(sessionId, true)
        val input = VoskSpeechInput(
            context = applicationContext,
            modelDirectory = modelDirectory,
            onPartial = { text ->
                runOnUiThread {
                    if (sessionId == speechRequestId) speechText.value = listOf(voskFinalTranscript, text).filter(String::isNotBlank).joinToString(" ").take(8_000)
                }
            },
            onResult = { text ->
                runOnUiThread {
                    if (sessionId == speechRequestId) {
                        if (text.isNotBlank()) {
                            voskFinalTranscript = listOf(voskFinalTranscript, text).filter(String::isNotBlank).joinToString(" ").take(8_000)
                        }
                        speechText.value = voskFinalTranscript
                    }
                }
            },
            onStatus = { message -> runOnUiThread { if (sessionId == speechRequestId) speechStatus.value = message } },
            onStopped = { runOnUiThread {
                // ViewModel session matching prevents an old cleanup callback from unlocking a newer session.
                viewModel.setSpeechModelInUse(sessionId, false)
                if (activeVoskSessionId == sessionId) activeVoskSessionId = null
                if (sessionId == speechRequestId) speechListening.value = false
            } }
        )
        voskSpeechInput = input
        speechStatus.value = "Loading your local Vosk model…"
        speechStartJob = lifecycleScope.launch(Dispatchers.IO, start = CoroutineStart.ATOMIC) {
            val currentJob = coroutineContext[Job]
            var started = false
            try {
                started = input.start()
            } finally {
                withContext(NonCancellable + Dispatchers.Main) {
                    if (sessionId != speechRequestId || voskSpeechInput !== input) {
                        input.cancel()
                        if (!started) {
                            viewModel.setSpeechModelInUse(sessionId, false)
                            if (activeVoskSessionId == sessionId) activeVoskSessionId = null
                        }
                    } else if (!started) {
                        speechListening.value = false
                        if (voskSpeechInput === input) voskSpeechInput = null
                        viewModel.setSpeechModelInUse(sessionId, false)
                        if (activeVoskSessionId == sessionId) activeVoskSessionId = null
                    }
                    if (speechStartJob === currentJob) speechStartJob = null
                    if (voskStartInProgressSessionId == sessionId) voskStartInProgressSessionId = null
                }
            }
        }
    }

    private fun stopOfflineSpeech() {
        pendingSpeechPermission = SpeechPermissionRequest.NONE
        val startingVosk = voskStartInProgressSessionId != null
        if (startingVosk) {
            speechRequestId++
            speechStartJob?.cancel()
            voskSpeechInput?.cancel()
            voskSpeechInput = null
            speechListening.value = false
            speechStatus.value = "Vosk model loading was cancelled."
            return
        }
        speechListening.value = false
        speechInput?.stop()
        val vosk = voskSpeechInput
        voskSpeechInput = null
        vosk?.stop()
        if (vosk != null) speechStatus.value = "Vosk listening stopped. Review the recognized text before sending."
    }

    private fun cancelOfflineSpeech() {
        val wasActive = speechListening.value || voskStartInProgressSessionId != null || speechStartJob?.isActive == true
        if (!wasActive && pendingSpeechPermission == SpeechPermissionRequest.NONE) return
        speechRequestId++
        pendingSpeechPermission = SpeechPermissionRequest.NONE
        pushToTalkHeld = false
        speechStartJob?.cancel()
        speechStartJob = null
        speechInput?.cancel()
        speechInput = null
        voskSpeechInput?.cancel()
        voskSpeechInput = null
        speechListening.value = false
        speechText.value = ""
        voskFinalTranscript = ""
        if (wasActive) speechStatus.value = "Voice input cancelled. Partial audio was not saved or sent."
    }

    override fun onResume() {
        super.onResume()
        viewModel.onHostResumed()
    }

    override fun onPause() {
        viewModel.onHostBackgrounded()
        // Android may pause the activity while showing the microphone permission dialog.
        if (pendingSpeechPermission == SpeechPermissionRequest.NONE) cancelOfflineSpeech()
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
        speechRequestId++
        speechStartJob?.cancel()
        speechStartJob = null
        speechInput?.release()
        voskSpeechInput?.release()
        textToSpeech?.stop()
        textToSpeech?.shutdown()
        speechInput = null
        voskSpeechInput = null
        textToSpeech = null
        super.onDestroy()
    }
}

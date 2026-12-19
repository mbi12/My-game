package com.seedzero.ai.voice

import android.app.ActivityManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.RecognitionListener
import org.vosk.android.SpeechService
import java.io.File
import java.util.concurrent.Executors

/** Microphone recognition backed only by the user-imported local Vosk model. */
class VoskSpeechInput(
    private val context: Context,
    private val modelDirectory: File,
    private val onPartial: (String) -> Unit,
    private val onResult: (String) -> Unit,
    private val onStatus: (String) -> Unit,
    private val onStopped: () -> Unit
) : RecognitionListener {
    private val lock = Any()
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile private var cancelled = false
    private var model: Model? = null
    private var recognizer: Recognizer? = null
    private var speechService: SpeechService? = null
    private var finished = false
    private var startInProgress = false
    private var stoppedNotified = false

    /** Call on a worker thread: native Vosk model initialization can use substantial time and RAM. */
    fun start(): Boolean {
        synchronized(lock) {
            if (finished || cancelled || startInProgress || speechService != null) return false
            startInProgress = true
        }

        var loadedModel: Model? = null
        var loadedRecognizer: Recognizer? = null
        var service: SpeechService? = null
        var started = false
        try {
            if (!VoskModelValidation.isValidModelRoot(modelDirectory)) {
                notifyStatus("The imported Vosk model is missing required files. Re-import a valid local Vosk model ZIP.")
                return false
            }
            ensureStartActive()
            notifyStatus("Checking available memory before loading the local Vosk model.")
            val activityManager = context.applicationContext.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val memoryInfo = ActivityManager.MemoryInfo()
            activityManager.getMemoryInfo(memoryInfo)
            val modelBytes = modelDirectory.walkTopDown().filter { it.isFile }.fold(0L) { total, file ->
                (total + file.length().coerceAtLeast(0L)).coerceAtMost(Long.MAX_VALUE)
            }
            val estimatedRequiredBytes = modelBytes + modelBytes / 2 + MIN_RUNTIME_RAM_MARGIN_BYTES
            if (memoryInfo.availMem < estimatedRequiredBytes) {
                throw IllegalStateException("There is not enough available RAM to safely load this model. Close other apps or import a smaller Vosk model.")
            }
            ensureStartActive()
            notifyStatus("Loading the imported Vosk model into memory. Audio stays on this device.")
            val createdModel = Model(modelDirectory.absolutePath)
            loadedModel = createdModel
            ensureStartActive()
            val createdRecognizer = Recognizer(createdModel, SAMPLE_RATE_HZ)
            loadedRecognizer = createdRecognizer
            ensureStartActive()
            val createdService = SpeechService(createdRecognizer, SAMPLE_RATE_HZ)
            service = createdService
            synchronized(lock) {
                if (cancelled || finished) throw StartCancelledException()
                model = createdModel
                recognizer = createdRecognizer
                speechService = createdService
            }
            if (!createdService.startListening(this, MAX_LISTENING_DURATION_MS)) {
                notifyStatus("The Vosk microphone service was already active. No second recognizer was started.")
                return false
            }
            synchronized(lock) {
                if (cancelled || finished) throw StartCancelledException()
                startInProgress = false
                started = true
            }
            notifyStatus("Listening with the imported offline Vosk model. Audio is not saved or sent online.")
            return true
        } catch (error: Exception) {
            if (error !is StartCancelledException && !cancelled) {
                notifyStatus("Could not start local Vosk recognition: ${error.message ?: "initialization failed"}. No network fallback was used.")
            }
            return false
        } catch (error: LinkageError) {
            if (!cancelled) {
                notifyStatus("The local Vosk native library could not start: ${error.message ?: "incompatible native runtime"}. No network fallback was used.")
            }
            return false
        } finally {
            if (!started) {
                try { service?.cancel() } catch (_: Throwable) { }
                try { service?.shutdown() } catch (_: Throwable) { }
                try { loadedRecognizer?.close() } catch (_: Throwable) { }
                try { loadedModel?.close() } catch (_: Throwable) { }
                synchronized(lock) {
                    if (speechService === service) speechService = null
                    if (recognizer === loadedRecognizer) recognizer = null
                    if (model === loadedModel) model = null
                    startInProgress = false
                    finished = true
                }
                notifyStoppedOnce()
            }
        }
    }

    /** Stop and deliver any final local transcript. Cleanup never blocks the caller/UI thread. */
    fun stop() = finish(cancel = false)

    /** Cancel without retaining a partial result; used for interruption and lifecycle cleanup. */
    fun cancel() {
        cancelled = true
        finish(cancel = true)
    }

    fun release() = cancel()

    private fun ensureStartActive() {
        if (cancelled || synchronized(lock) { finished }) throw StartCancelledException()
    }

    private fun finish(cancel: Boolean, stopService: Boolean = true) {
        if (cancel) cancelled = true
        val resources = synchronized(lock) {
            if (finished) return
            finished = true
            // During native startup, start() owns local resources and releases them before
            // notifying the owner. This keeps model replacement/removal blocked until then.
            if (startInProgress) return
            Triple(speechService, recognizer, model).also {
                speechService = null
                recognizer = null
                model = null
            }
        }
        cleanupExecutor.execute {
            val service = resources.first
            try {
                try {
                    if (cancel) service?.cancel() else if (stopService) service?.stop()
                } catch (_: Throwable) { }
                try { service?.shutdown() } catch (_: Throwable) { }
                try { resources.second?.close() } catch (_: Throwable) { }
                try { resources.third?.close() } catch (_: Throwable) { }
            } finally {
                notifyStoppedOnce()
            }
        }
    }

    private fun notifyStoppedOnce() {
        val shouldNotify = synchronized(lock) {
            if (stoppedNotified) false else {
                stoppedNotified = true
                true
            }
        }
        if (shouldNotify) mainHandler.post { onStopped() }
    }

    override fun onPartialResult(hypothesis: String) {
        val partial = try { JSONObject(hypothesis).optString("partial").trim() } catch (_: Exception) { "" }
        if (partial.isNotBlank()) mainHandler.post { if (!cancelled) onPartial(partial) }
    }

    override fun onResult(hypothesis: String) {
        val result = try { JSONObject(hypothesis).optString("text").trim() } catch (_: Exception) { "" }
        if (result.isNotBlank()) mainHandler.post { if (!cancelled) onResult(result) }
    }

    override fun onFinalResult(hypothesis: String) {
        val result = try { JSONObject(hypothesis).optString("text").trim() } catch (_: Exception) { "" }
        mainHandler.post {
            if (!cancelled && result.isNotBlank()) onResult(result)
            finish(cancel = false, stopService = false)
        }
    }

    override fun onError(exception: Exception) {
        if (!cancelled) notifyStatus("Local Vosk recognition stopped: ${exception.message ?: "audio or model error"}. No network fallback was used.", force = true)
        finish(cancel = true)
    }

    override fun onTimeout() {
        if (!cancelled) notifyStatus("Local Vosk recognition timed out. Try again.", force = true)
        finish(cancel = true)
    }

    private fun notifyStatus(message: String, force: Boolean = false) {
        mainHandler.post { if (force || !cancelled) onStatus(message) }
    }

    private class StartCancelledException : Exception()

    companion object {
        const val SAMPLE_RATE_HZ = 16_000f
        const val MAX_LISTENING_DURATION_MS = 5 * 60 * 1_000
        const val MIN_RUNTIME_RAM_MARGIN_BYTES = 128L * 1_024 * 1_024
        private val cleanupExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "nova-vosk-cleanup").apply { isDaemon = true }
        }
    }
}

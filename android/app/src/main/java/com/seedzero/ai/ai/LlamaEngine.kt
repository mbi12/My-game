package com.seedzero.ai.ai

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import kotlin.math.max

 data class ChatTurn(val role: String, val content: String)

data class GenerationConfig(
    val mode: String = "balanced",
    val threads: Int = 3,
    val contextTokens: Int = 1_024,
    val maxTokens: Int = 128,
    val temperature: Float = 0.7f,
    val topK: Int = 40,
    val topP: Float = 0.9f,
    val repetitionPenalty: Float = 1.1f
) {
    fun validated() = copy(
        threads = threads.coerceIn(1, 4),
        contextTokens = contextTokens.coerceIn(512, 2_048),
        maxTokens = maxTokens.coerceIn(16, 256),
        temperature = temperature.coerceIn(0.05f, 2.0f),
        topK = topK.coerceIn(1, 100),
        topP = topP.coerceIn(0.05f, 1.0f),
        repetitionPenalty = repetitionPenalty.coerceIn(0.8f, 1.5f)
    )

    companion object {
        fun forMode(mode: String): GenerationConfig = when (mode.lowercase()) {
            "battery" -> GenerationConfig(mode = "battery", threads = 2, contextTokens = 768, maxTokens = 64)
            "performance" -> GenerationConfig(mode = "performance", threads = 4, contextTokens = 2_048, maxTokens = 256)
            else -> GenerationConfig()
        }
    }
}

data class GenerationResult(
    val text: String,
    val stopped: Boolean,
    val tokens: Int,
    val durationMs: Long
) {
    val tokensPerSecond: Double get() = if (durationMs > 0) tokens * 1_000.0 / durationMs else 0.0
}

data class ModelLoadResult(val loaded: Boolean, val durationMs: Long, val error: String? = null)

/** JNI bridge to the pinned llama.cpp CPU engine. Generation is serialized and cancellable. */
class LlamaEngine {
    companion object {
        val available: Boolean = try {
            System.loadLibrary("seedzero")
            true
        } catch (_: UnsatisfiedLinkError) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    private val mutex = Mutex()
    @Volatile private var loaded = false
    @Volatile private var generating = false
    @Volatile private var stopRequested = false
    @Volatile private var tokenCallback: ((String) -> Unit)? = null
    @Volatile private var tokenCount = 0
    private val utf8 = Utf8StreamDecoder()
    private var output = StringBuilder()

    private external fun nativeLoad(path: String): Boolean
    private external fun nativeGenerate(
        roles: Array<String>,
        contents: Array<String>,
        threads: Int,
        contextTokens: Int,
        maxTokens: Int,
        temperature: Float,
        topK: Int,
        topP: Float,
        repetitionPenalty: Float
    ): Int
    private external fun nativeStop()
    private external fun nativeResetStop()
    private external fun nativeUnload()

    val isLoaded: Boolean get() = loaded
    val isGenerating: Boolean get() = generating
    val isStopRequested: Boolean get() = stopRequested

    /** Resets cancellation before a request starts, including prompt building and model loading. */
    fun beginGenerationRequest() {
        if (generating) return
        stopRequested = false
        if (available) nativeResetStop()
    }

    suspend fun load(path: String): ModelLoadResult = mutex.withLock {
        if (!available) return@withLock ModelLoadResult(false, 0, "The native inference engine is unavailable in this build.")
        if (stopRequested) return@withLock ModelLoadResult(false, 0, "Model loading was cancelled.")
        withContext(Dispatchers.IO) {
            val started = System.nanoTime()
            try {
                if (loaded) {
                    nativeUnload()
                    loaded = false
                }
                if (stopRequested) return@withContext ModelLoadResult(false, 0, "Model loading was cancelled.")
                loaded = nativeLoad(path)
                if (stopRequested) {
                    if (loaded) nativeUnload()
                    loaded = false
                    return@withContext ModelLoadResult(false, (System.nanoTime() - started) / 1_000_000L, "Model loading was cancelled.")
                }
                val elapsed = (System.nanoTime() - started) / 1_000_000L
                ModelLoadResult(loaded, elapsed, if (loaded) null else "llama.cpp could not load this model. Check compatibility and available RAM.")
            } catch (error: OutOfMemoryError) {
                loaded = false
                ModelLoadResult(false, (System.nanoTime() - started) / 1_000_000L, "Not enough free memory to load this model. Try the smaller Qwen 0.5B model or close other apps.")
            } catch (error: Exception) {
                loaded = false
                ModelLoadResult(false, (System.nanoTime() - started) / 1_000_000L, error.message ?: "Model loading failed.")
            }
        }
    }

    suspend fun generate(
        modelPath: String,
        turns: List<ChatTurn>,
        config: GenerationConfig,
        onDelta: (String) -> Unit
    ): GenerationResult = mutex.withLock {
        check(available) { "The native inference engine is unavailable in this build." }
        try {
            withContext(Dispatchers.IO) {
                val started = System.nanoTime()
                tokenCount = 0
                output = StringBuilder()
                utf8.reset()
                if (stopRequested) {
                    return@withContext GenerationResult("", stopped = true, tokens = 0, durationMs = max(1L, (System.nanoTime() - started) / 1_000_000L))
                }
                if (!loaded) {
                    loaded = try { nativeLoad(modelPath) } catch (_: OutOfMemoryError) { false }
                    if (stopRequested) {
                        if (loaded) nativeUnload()
                        loaded = false
                        return@withContext GenerationResult("", stopped = true, tokens = 0, durationMs = max(1L, (System.nanoTime() - started) / 1_000_000L))
                    }
                    if (!loaded) throw IllegalStateException("The model could not be loaded. It may be too large for available RAM or incompatible with llama.cpp.")
                }
                if (stopRequested) {
                    return@withContext GenerationResult("", stopped = true, tokens = 0, durationMs = max(1L, (System.nanoTime() - started) / 1_000_000L))
                }
                val selected = config.validated()
                val roles = turns.map { it.role }.toTypedArray()
                val contents = turns.map { it.content }.toTypedArray()
                tokenCallback = onDelta
                generating = true
                val result: Int
                try {
                    result = nativeGenerate(
                        roles, contents, selected.threads, selected.contextTokens, selected.maxTokens,
                        selected.temperature, selected.topK, selected.topP, selected.repetitionPenalty
                    )
                    val finalText = utf8.finish()
                    if (finalText.isNotEmpty()) {
                        output.append(finalText)
                        onDelta(finalText)
                    }
                } finally {
                    generating = false
                    tokenCallback = null
                }
                if (result < 0) throw IllegalStateException(errorForCode(result, selected.contextTokens))
                GenerationResult(
                    output.toString().trim(),
                    stopped = result == 1,
                    tokens = tokenCount,
                    durationMs = max(1L, (System.nanoTime() - started) / 1_000_000L)
                )
            }
        } finally {
            // The native stop flag only applies to the request that set it.
            stopRequested = false
            if (available) nativeResetStop()
        }
    }

    /** Called by JNI once for each token piece. The decoder holds split UTF-8 sequences. */
    @Suppress("unused")
    fun onToken(bytes: ByteArray) {
        if (bytes.isEmpty()) return
        val delta = synchronized(utf8) { utf8.decode(bytes) }
        tokenCount++
        if (delta.isNotEmpty()) {
            synchronized(this) { output.append(delta) }
            tokenCallback?.invoke(delta)
        }
    }

    fun stop() {
        stopRequested = true
        if (available) nativeStop()
    }

    /** Clears a stop requested before native generation when prompt/model setup failed. */
    fun finishCancelledRequest() {
        if (generating) return
        stopRequested = false
        if (available) nativeResetStop()
    }

    /** Releases the process-global native model without blocking the UI lifecycle callback. */
    fun release() {
        stop()
        if (!available) return
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try { unload() } catch (_: Exception) { }
        }
    }

    suspend fun unload() = mutex.withLock {
        withContext(Dispatchers.IO) {
            if (available && loaded && !generating) nativeUnload()
            loaded = false
        }
    }

    private fun errorForCode(code: Int, context: Int): String = when (code) {
        -3 -> "Could not allocate the inference context. Try Battery saver or a smaller model."
        -5 -> "This conversation is too long for the $context-token context. Start a new chat or use a shorter message."
        -6 -> "The model failed while processing this request. Try a smaller context or model."
        -8, -9 -> "The token stream could not be delivered safely."
        else -> "Local inference failed (engine code $code). Your saved conversations and memories are unchanged."
    }

    private class Utf8StreamDecoder {
        private var decoder = newDecoder()
        private var carry = ByteArray(0)

        @Synchronized fun reset() {
            decoder = newDecoder()
            carry = ByteArray(0)
        }

        @Synchronized fun decode(bytes: ByteArray): String = decodeInternal(bytes, false)

        @Synchronized fun finish(): String {
            val result = decodeInternal(ByteArray(0), true)
            decoder = newDecoder()
            carry = ByteArray(0)
            return result
        }

        private fun decodeInternal(bytes: ByteArray, end: Boolean): String {
            val inputBytes = carry + bytes
            val input = ByteBuffer.wrap(inputBytes)
            val output = CharBuffer.allocate(max(8, inputBytes.size * 2 + 4))
            decoder.decode(input, output, end)
            if (end) decoder.flush(output)
            carry = ByteArray(input.remaining())
            input.get(carry)
            output.flip()
            return output.toString()
        }

        private fun newDecoder() = StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPLACE)
            .onUnmappableCharacter(CodingErrorAction.REPLACE)
    }
}

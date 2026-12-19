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
    val maxTokens: Int = 96,
    val promptBatchSize: Int = 128,
    val temperature: Float = 0.6f,
    val topK: Int = 30,
    val topP: Float = 0.9f,
    val repetitionPenalty: Float = 1.08f,
    val conversationTurns: Int = 3,
    val fastResponseMode: Boolean = true
) {
    fun validated() = copy(
        threads = threads.coerceIn(1, 4),
        contextTokens = contextTokens.coerceIn(512, 2_048),
        maxTokens = maxTokens.coerceIn(8, 256),
        promptBatchSize = promptBatchSize.coerceIn(32, 512),
        temperature = temperature.coerceIn(0.05f, 2.0f),
        topK = topK.coerceIn(1, 100),
        topP = topP.coerceIn(0.05f, 1.0f),
        repetitionPenalty = repetitionPenalty.coerceIn(0.8f, 1.5f),
        conversationTurns = conversationTurns.coerceIn(0, 8)
    )

    companion object {
        fun forMode(mode: String): GenerationConfig = when (mode.lowercase()) {
            "ultra_fast", "battery" -> GenerationConfig(mode = "ultra_fast", threads = 2, contextTokens = 512, maxTokens = 48, conversationTurns = 1)
            "high_quality", "performance" -> GenerationConfig(mode = "high_quality", threads = 4, contextTokens = 2_048, maxTokens = 192, promptBatchSize = 256, conversationTurns = 4, fastResponseMode = false)
            "custom" -> GenerationConfig(mode = "custom")
            else -> GenerationConfig()
        }
    }
}

data class NativeGenerationMetrics(
    val promptTokens: Int = 0,
    val contextCreationMs: Long = 0,
    val promptFormattingMs: Long = 0,
    val promptTokenizationMs: Long = 0,
    val promptProcessingMs: Long = 0,
    val timeToFirstTokenMs: Long = 0,
    val generatedTokens: Int = 0,
    val generationMs: Long = 0,
    val nativeTotalMs: Long = 0,
    val reusedPrefixTokens: Int = 0
) {
    val processedPromptTokens: Int get() = (promptTokens - reusedPrefixTokens).coerceAtLeast(0)
    val generationTokensPerSecond: Double
        get() = if (generationMs > 0) generatedTokens * 1_000.0 / generationMs else 0.0
    val promptTokensPerSecond: Double
        get() = if (promptProcessingMs > 0) processedPromptTokens * 1_000.0 / promptProcessingMs else 0.0
}

data class GenerationResult(
    val text: String,
    val stopped: Boolean,
    val tokens: Int,
    val durationMs: Long,
    val metrics: NativeGenerationMetrics = NativeGenerationMetrics()
) {
    /** Kept for existing callers; this is generation-only, not prompt-inclusive. */
    val tokensPerSecond: Double get() = metrics.generationTokensPerSecond
}

data class ModelLoadResult(val loaded: Boolean, val durationMs: Long, val error: String? = null)

data class BenchmarkResult(
    val threads: Int,
    val promptTokens: Int,
    val promptProcessingMs: Long,
    val promptTokensPerSecond: Double,
    val generatedTokens: Int,
    val generationMs: Long,
    val generationTokensPerSecond: Double,
    val contextCreationMs: Long
)

data class BenchmarkReport(
    val results: List<BenchmarkResult>,
    val recommendedThreads: Int?,
    val completed: Boolean,
    val message: String? = null
)

/** JNI bridge to pinned llama.cpp CPU inference; model/context stay alive between warm requests. */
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

        private const val METRIC_COUNT = 11
    }

    private val mutex = Mutex()
    @Volatile private var loaded = false
    @Volatile private var generating = false
    @Volatile private var stopRequested = false
    @Volatile private var tokenCallback: ((String) -> Unit)? = null
    private var tokenCount = 0
    private val utf8 = Utf8StreamDecoder()
    private var output = StringBuilder()
    @Volatile private var cachedModelName: String = ""

    private external fun nativeLoad(path: String): Boolean
    private external fun nativeGenerate(
        roles: Array<String>,
        contents: Array<String>,
        cacheScope: Long,
        threads: Int,
        contextTokens: Int,
        maxTokens: Int,
        promptBatchSize: Int,
        temperature: Float,
        topK: Int,
        topP: Float,
        repetitionPenalty: Float
    ): Int
    private external fun nativeCountPromptTokens(roles: Array<String>, contents: Array<String>): Int
    private external fun nativeReadMetrics(): LongArray
    private external fun nativeReadModelName(): String
    private external fun nativeClearCache()
    private external fun nativeStop()
    private external fun nativeResetStop()
    private external fun nativeUnload()

    val isLoaded: Boolean get() = loaded
    val isGenerating: Boolean get() = generating
    val isStopRequested: Boolean get() = stopRequested
    val modelMetadataName: String get() = cachedModelName

    /** Reset cancellation before prompt preparation/model loading for a new request. */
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
                    val name = try { nativeReadModelName() } catch (_: Exception) { "" }
                    cachedModelName = name
                    return@withContext ModelLoadResult(true, 0, null)
                }
                if (stopRequested) return@withContext ModelLoadResult(false, 0, "Model loading was cancelled.")
                loaded = nativeLoad(path)
                if (stopRequested) {
                    if (loaded) nativeUnload()
                    loaded = false
                    cachedModelName = ""
                    return@withContext ModelLoadResult(false, elapsedMs(started), "Model loading was cancelled.")
                }
                if (loaded) cachedModelName = try { nativeReadModelName() } catch (_: Exception) { "" }
                val elapsed = elapsedMs(started)
                ModelLoadResult(loaded, elapsed, if (loaded) null else "llama.cpp could not load this model. Check compatibility and available RAM.")
            } catch (_: OutOfMemoryError) {
                loaded = false
                cachedModelName = ""
                ModelLoadResult(false, elapsedMs(started), "Not enough free memory to load this model. Try the smaller Qwen 0.5B model or close other apps.")
            } catch (error: Exception) {
                loaded = false
                cachedModelName = ""
                ModelLoadResult(false, elapsedMs(started), error.message ?: "Model loading failed.")
            }
        }
    }

    suspend fun countPromptTokens(turns: List<ChatTurn>): Int = mutex.withLock {
        check(available) { "The native llama.cpp engine is unavailable." }
        check(loaded) { "Load the local model before measuring prompt tokens." }
        withContext(Dispatchers.IO) {
            val roles = turns.map { it.role }.toTypedArray()
            val contents = turns.map { it.content }.toTypedArray()
            val count = nativeCountPromptTokens(roles, contents)
            if (count < 0) throw IllegalStateException(errorForCode(count, 0))
            count
        }
    }

    suspend fun generate(
        modelPath: String,
        cacheScope: Long,
        turns: List<ChatTurn>,
        config: GenerationConfig,
        onDelta: (String) -> Unit
    ): GenerationResult = mutex.withLock {
        check(available) { "The native llama.cpp engine is unavailable in this build." }
        try {
            withContext(Dispatchers.IO) {
                tokenCount = 0
                output = StringBuilder()
                utf8.reset()
                if (stopRequested) return@withContext GenerationResult("", true, 0, 1)
                if (!loaded) {
                    loaded = try { nativeLoad(modelPath) } catch (_: OutOfMemoryError) { false }
                    if (!loaded) throw IllegalStateException("The model could not be loaded. It may be too large for available RAM or incompatible with llama.cpp.")
                    cachedModelName = try { nativeReadModelName() } catch (_: Exception) { "" }
                }
                if (stopRequested) return@withContext GenerationResult("", true, 0, 1)

                val selected = config.validated()
                val roles = turns.map { it.role }.toTypedArray()
                val contents = turns.map { it.content }.toTypedArray()
                tokenCallback = onDelta
                generating = true
                val status: Int
                val rawMetrics: LongArray
                try {
                    status = nativeGenerate(
                        roles, contents, cacheScope, selected.threads, selected.contextTokens,
                        selected.maxTokens, selected.promptBatchSize, selected.temperature,
                        selected.topK, selected.topP, selected.repetitionPenalty
                    )
                    rawMetrics = nativeReadMetrics()
                    val finalText = utf8.finish()
                    if (finalText.isNotEmpty()) {
                        synchronized(output) { output.append(finalText) }
                        onDelta(finalText)
                    }
                } finally {
                    generating = false
                    tokenCallback = null
                }
                val metrics = parseMetrics(rawMetrics)
                tokenCount = metrics.generatedTokens
                val resultText = synchronized(output) { output.toString().trim() }
                if (status < 0) throw IllegalStateException(errorForCode(status, selected.contextTokens))
                GenerationResult(resultText, status == 1, metrics.generatedTokens, max(1L, metrics.nativeTotalMs), metrics)
            }
        } finally {
            stopRequested = false
            if (available) nativeResetStop()
        }
    }

    /**
     * Two fixed-prompt trials for each thread count are measured on this device. Failed or
     * inconsistent settings are excluded from the recommendation rather than fabricated.
     */
    suspend fun benchmark(): BenchmarkReport = mutex.withLock {
        check(available) { "The native llama.cpp engine is unavailable in this build." }
        check(loaded) { "Load a model before benchmarking." }
        var wasStopped = false
        try {
            withContext(Dispatchers.IO) {
                val prompt = listOf(
                    ChatTurn("system", "You are NOVA, a concise offline assistant."),
                    ChatTurn("user", "Reply with exactly two words: NOVA ready.")
                )
                val config = GenerationConfig(
                    mode = "benchmark", contextTokens = 512, maxTokens = 12,
                    promptBatchSize = 128, temperature = 0.1f, topK = 1, topP = 1.0f,
                    conversationTurns = 0, fastResponseMode = true
                ).validated()
                val results = ArrayList<BenchmarkResult>()
                for (threads in listOf(2, 3, 4)) {
                    val trials = ArrayList<NativeGenerationMetrics>(2)
                    var stable = true
                    for (trial in 0 until 2) {
                        if (stopRequested) {
                            wasStopped = true
                            stable = false
                            break
                        }
                        tokenCount = 0
                        output = StringBuilder()
                        utf8.reset()
                        tokenCallback = {}
                        generating = true
                        val status: Int
                        val nativeMetrics: LongArray
                        try {
                            status = nativeGenerate(
                                prompt.map { it.role }.toTypedArray(), prompt.map { it.content }.toTypedArray(),
                                Long.MIN_VALUE + threads * 10L + trial, threads, config.contextTokens,
                                config.maxTokens, config.promptBatchSize, config.temperature,
                                config.topK, config.topP, config.repetitionPenalty
                            )
                            nativeMetrics = nativeReadMetrics()
                            utf8.finish()
                        } finally {
                            generating = false
                            tokenCallback = null
                        }
                        if (status != 0) {
                            stable = false
                            wasStopped = status == 1 || stopRequested
                            break
                        }
                        val measured = parseMetrics(nativeMetrics)
                        if (measured.promptTokens <= 0 || measured.generatedTokens <= 0 || measured.promptProcessingMs <= 0 || measured.generationMs <= 0) {
                            stable = false
                            break
                        }
                        trials += measured
                    }
                    if (stable && trials.size == 2 && !stablePair(trials[0], trials[1])) {
                        stable = false
                    }
                    if (stable && trials.size == 2) {
                        val promptTokens = trials.map { it.promptTokens }.average().toInt().coerceAtLeast(1)
                        val promptMs = trials.map { it.promptProcessingMs }.average().toLong().coerceAtLeast(1L)
                        val generated = trials.map { it.generatedTokens }.average().toInt().coerceAtLeast(1)
                        val generationMs = trials.map { it.generationMs }.average().toLong().coerceAtLeast(1L)
                        results += BenchmarkResult(
                            threads = threads,
                            promptTokens = promptTokens,
                            promptProcessingMs = promptMs,
                            promptTokensPerSecond = promptTokens * 1_000.0 / promptMs,
                            generatedTokens = generated,
                            generationMs = generationMs,
                            generationTokensPerSecond = generated * 1_000.0 / generationMs,
                            contextCreationMs = trials.map { it.contextCreationMs }.average().toLong()
                        )
                    }
                    if (wasStopped) break
                }
                val recommendation = fastestRecommendation(results)
                val message = when {
                    wasStopped -> "Benchmark stopped. Only fully measured, repeated profiles are shown."
                    results.isEmpty() -> "No thread profile produced two consistent valid measurements. Try again after the device cools."
                    results.size < 3 -> "Some profiles did not produce two consistent valid trials; the recommendation uses only stable measured results."
                    else -> null
                }
                BenchmarkReport(results, recommendation, completed = !wasStopped && results.size == 3, message = message)
            }
        } finally {
            generating = false
            tokenCallback = null
            stopRequested = false
            if (available) {
                nativeResetStop()
                nativeClearCache()
            }
        }
    }

    private fun stablePair(first: NativeGenerationMetrics, second: NativeGenerationMetrics): Boolean {
        fun withinFiftyPercent(a: Long, b: Long): Boolean {
            val smaller = minOf(a, b)
            val larger = maxOf(a, b)
            return smaller > 0 && larger.toDouble() / smaller.toDouble() <= 1.5
        }
        return withinFiftyPercent(first.promptProcessingMs, second.promptProcessingMs) &&
            withinFiftyPercent(first.generationMs, second.generationMs)
    }

    private fun fastestRecommendation(results: List<BenchmarkResult>): Int? = results
        .minByOrNull { it.promptProcessingMs + it.generationMs }
        ?.threads

    /** JNI delivers batches of token bytes; the decoder carries incomplete UTF-8 across callbacks. */
    @Suppress("unused")
    fun onToken(bytes: ByteArray, count: Int) {
        if (bytes.isEmpty()) return
        val delta = synchronized(utf8) { utf8.decode(bytes) }
        tokenCount += count.coerceAtLeast(0)
        if (delta.isNotEmpty()) {
            synchronized(output) { output.append(delta) }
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

    /** Releases native resources off the UI thread. */
    fun release() {
        stop()
        if (!available) return
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try { unload() } catch (_: Exception) { }
        }
    }

    suspend fun clearConversationCache() = mutex.withLock {
        withContext(Dispatchers.IO) {
            if (available && loaded && !generating) nativeClearCache()
        }
    }

    suspend fun unload() = mutex.withLock {
        withContext(Dispatchers.IO) {
            if (available && loaded && !generating) nativeUnload()
            loaded = false
            cachedModelName = ""
        }
    }

    private fun parseMetrics(values: LongArray): NativeGenerationMetrics {
        if (values.size < METRIC_COUNT) return NativeGenerationMetrics()
        return NativeGenerationMetrics(
            promptTokens = values[1].toInt().coerceAtLeast(0),
            contextCreationMs = values[2].coerceAtLeast(0),
            promptFormattingMs = values[3].coerceAtLeast(0),
            promptTokenizationMs = values[4].coerceAtLeast(0),
            promptProcessingMs = values[5].coerceAtLeast(0),
            timeToFirstTokenMs = values[6].coerceAtLeast(0),
            generatedTokens = values[7].toInt().coerceAtLeast(0),
            generationMs = values[8].coerceAtLeast(0),
            nativeTotalMs = values[9].coerceAtLeast(0),
            reusedPrefixTokens = values[10].toInt().coerceAtLeast(0)
        )
    }

    private fun errorForCode(code: Int, context: Int): String = when (code) {
        -1 -> "No GGUF model is loaded."
        -2 -> "The loaded model has no usable tokenizer vocabulary."
        -3 -> "Could not allocate the inference context. Try a smaller context or model."
        -4 -> "The prompt could not be tokenized."
        -5 -> "This prompt and requested reply exceed the $context-token context. NOVA trims history using actual model token counts; shorten the latest message or lower the reply limit."
        -6 -> "The model failed while processing this request. Try a smaller context or model."
        -7 -> "The native sampling pipeline could not be allocated."
        -8, -9 -> "The token stream could not be delivered safely."
        -10 -> "Local inference failed in the native engine."
        -11 -> "The prompt roles and contents could not be read safely."
        else -> "Local inference failed (engine code $code). Your saved conversations and memories are unchanged."
    }

    private fun elapsedMs(startNanos: Long): Long = max(1L, (System.nanoTime() - startNanos) / 1_000_000L)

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
            val chars = CharBuffer.allocate(max(8, inputBytes.size * 2 + 4))
            decoder.decode(input, chars, end)
            if (end) decoder.flush(chars)
            carry = ByteArray(input.remaining())
            input.get(carry)
            chars.flip()
            return chars.toString()
        }

        private fun newDecoder() = StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPLACE)
            .onUnmappableCharacter(CodingErrorAction.REPLACE)
    }
}

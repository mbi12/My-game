package com.seedzero.ai.data

import android.content.Context
import com.seedzero.ai.ai.GenerationConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

 data class AppSettings(
    val performanceProfile: String = "balanced",
    val cpuThreads: Int = 3,
    val contextTokens: Int = 1_024,
    val maxTokens: Int = 96,
    val promptBatchSize: Int = 128,
    val temperature: Float = 0.6f,
    val modelInactivityTimeoutSeconds: Int = 300,
    val conversationTurns: Int = 3,
    val fastResponseMode: Boolean = true,
    val useSavedContext: Boolean = true,
    val speechEnabled: Boolean = false,
    val speechBackend: String = "auto",
    val ownerName: String = "",
    /** Module 02: gates automatic learning and recall of structured personal facts. */
    val personalMemoryEnabled: Boolean = true,
    /** Module 02: privacy switch; blocks both reading and writing personal knowledge. */
    val memoryPrivateMode: Boolean = false
) {
    fun generationConfig(): GenerationConfig = GenerationConfig(
        mode = performanceProfile,
        threads = cpuThreads,
        contextTokens = contextTokens,
        maxTokens = maxTokens,
        promptBatchSize = promptBatchSize,
        temperature = temperature,
        conversationTurns = conversationTurns,
        fastResponseMode = fastResponseMode
    ).validated()

    companion object {
        fun forProfile(profile: String, previous: AppSettings = AppSettings()): AppSettings = when (profile) {
            "ultra_fast" -> previous.copy(
                performanceProfile = profile,
                cpuThreads = 2,
                contextTokens = 512,
                maxTokens = 48,
                promptBatchSize = 128,
                conversationTurns = 1,
                fastResponseMode = true
            )
            "high_quality" -> previous.copy(
                performanceProfile = profile,
                cpuThreads = 4,
                contextTokens = 2_048,
                maxTokens = 192,
                promptBatchSize = 256,
                conversationTurns = 4,
                fastResponseMode = false
            )
            "custom" -> previous.copy(performanceProfile = "custom")
            else -> previous.copy(
                performanceProfile = "balanced",
                cpuThreads = 3,
                contextTokens = 1_024,
                maxTokens = 96,
                promptBatchSize = 128,
                conversationTurns = 3,
                temperature = 0.6f,
                fastResponseMode = true
            )
        }

        fun profileDefaults(profile: String): AppSettings = when (profile) {
            "ultra_fast" -> forProfile("ultra_fast")
            "high_quality" -> forProfile("high_quality")
            "custom" -> forProfile("custom")
            else -> AppSettings()
        }
    }
}

/** Explicitly local user preferences; no account, analytics, or network preferences exist. */
class AssistantPreferences(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences("nova_settings", Context.MODE_PRIVATE)
    private val mutableSettings = MutableStateFlow(read())
    val settings: StateFlow<AppSettings> = mutableSettings.asStateFlow()

    @Synchronized
    fun update(transform: (AppSettings) -> AppSettings) {
        val updated = transform(mutableSettings.value)
        val next = updated.copy(
            performanceProfile = updated.performanceProfile.takeIf { it in PROFILES } ?: "balanced",
            cpuThreads = updated.cpuThreads.coerceIn(1, 4),
            contextTokens = updated.contextTokens.coerceIn(512, 2_048),
            maxTokens = updated.maxTokens.coerceIn(16, 256),
            promptBatchSize = updated.promptBatchSize.coerceIn(32, 512),
            temperature = updated.temperature.coerceIn(0.05f, 2.0f),
            modelInactivityTimeoutSeconds = updated.modelInactivityTimeoutSeconds.coerceIn(0, 3_600),
            conversationTurns = updated.conversationTurns.coerceIn(0, 8),
            speechBackend = updated.speechBackend.takeIf { it in SPEECH_BACKENDS } ?: "auto",
            ownerName = updated.ownerName.trim().take(80)
        )
        preferences.edit()
            .putString("performance_profile", next.performanceProfile)
            .putString("performance_mode", legacyMode(next.performanceProfile))
            .putInt("cpu_threads", next.cpuThreads)
            .putInt("context_tokens", next.contextTokens)
            .putInt("max_tokens", next.maxTokens)
            .putInt("prompt_batch_size", next.promptBatchSize)
            .putFloat("temperature", next.temperature)
            .putInt("model_inactivity_timeout_seconds", next.modelInactivityTimeoutSeconds)
            .putInt("conversation_turns", next.conversationTurns)
            .putBoolean("fast_response_mode", next.fastResponseMode)
            .putBoolean("use_saved_context", next.useSavedContext)
            .putBoolean("speech_enabled", next.speechEnabled)
            .putString("speech_backend", next.speechBackend)
            .putString("owner_name", next.ownerName)
            .putBoolean("personal_memory_enabled", next.personalMemoryEnabled)
            .putBoolean("memory_private_mode", next.memoryPrivateMode)
            .apply()
        mutableSettings.value = next
    }

    private fun read(): AppSettings {
        val oldMode = preferences.getString("performance_mode", "balanced")
        val profile = preferences.getString("performance_profile", null)?.takeIf { it in PROFILES } ?: when (oldMode) {
            "battery" -> "ultra_fast"
            "performance" -> "high_quality"
            else -> "balanced"
        }
        val defaults = AppSettings.profileDefaults(profile)
        return AppSettings(
            performanceProfile = profile,
            cpuThreads = preferences.getInt("cpu_threads", defaults.cpuThreads).coerceIn(1, 4),
            contextTokens = preferences.getInt("context_tokens", defaults.contextTokens).coerceIn(512, 2_048),
            maxTokens = preferences.getInt("max_tokens", defaults.maxTokens).coerceIn(16, 256),
            promptBatchSize = preferences.getInt("prompt_batch_size", defaults.promptBatchSize).coerceIn(32, 512),
            temperature = preferences.getFloat("temperature", defaults.temperature).coerceIn(0.05f, 2.0f),
            modelInactivityTimeoutSeconds = preferences.getInt("model_inactivity_timeout_seconds", 300).coerceIn(0, 3_600),
            conversationTurns = preferences.getInt("conversation_turns", defaults.conversationTurns).coerceIn(0, 8),
            fastResponseMode = preferences.getBoolean("fast_response_mode", true),
            useSavedContext = preferences.getBoolean("use_saved_context", true),
            speechEnabled = preferences.getBoolean("speech_enabled", false),
            speechBackend = preferences.getString("speech_backend", "auto")?.takeIf { it in SPEECH_BACKENDS } ?: "auto",
            ownerName = preferences.getString("owner_name", "").orEmpty().take(80),
            personalMemoryEnabled = preferences.getBoolean("personal_memory_enabled", true),
            memoryPrivateMode = preferences.getBoolean("memory_private_mode", false)
        )
    }

    private fun legacyMode(profile: String): String = when (profile) {
        "ultra_fast" -> "battery"
        "high_quality" -> "performance"
        else -> "balanced"
    }

    companion object {
        val PROFILES = setOf("ultra_fast", "balanced", "high_quality", "custom")
        val SPEECH_BACKENDS = setOf("auto", "vosk", "android")
    }
}

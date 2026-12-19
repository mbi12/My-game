package com.seedzero.ai.data

import android.content.Context
import com.seedzero.ai.ai.GenerationConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

 data class AppSettings(
    val performanceMode: String = "balanced",
    val maxTokens: Int = 128,
    val contextTokens: Int = 1_024,
    val useSavedContext: Boolean = true,
    val speechEnabled: Boolean = false
) {
    fun generationConfig(): GenerationConfig = GenerationConfig.forMode(performanceMode).copy(
        contextTokens = contextTokens,
        maxTokens = maxTokens
    ).validated()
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
            performanceMode = updated.performanceMode.takeIf { it in MODES } ?: "balanced",
            contextTokens = updated.contextTokens.coerceIn(512, 2_048),
            maxTokens = updated.maxTokens.coerceIn(16, 256)
        )
        preferences.edit()
            .putString("performance_mode", next.performanceMode)
            .putInt("context_tokens", next.contextTokens)
            .putInt("max_tokens", next.maxTokens)
            .putBoolean("use_saved_context", next.useSavedContext)
            .putBoolean("speech_enabled", next.speechEnabled)
            .apply()
        mutableSettings.value = next
    }

    private fun read() = AppSettings(
        performanceMode = preferences.getString("performance_mode", "balanced")?.takeIf { it in MODES } ?: "balanced",
        maxTokens = preferences.getInt("max_tokens", 128).coerceIn(16, 256),
        contextTokens = preferences.getInt("context_tokens", 1_024).coerceIn(512, 2_048),
        useSavedContext = preferences.getBoolean("use_saved_context", true),
        speechEnabled = preferences.getBoolean("speech_enabled", false)
    )

    companion object {
        val MODES = setOf("battery", "balanced", "performance")
    }
}

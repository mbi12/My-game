package com.seedzero.ai.ai

import com.seedzero.ai.data.AppSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GenerationConfigTest {
    @Test
    fun performanceProfilesUseRequestedBalancedDefaults() {
        val ultraFast = GenerationConfig.forMode("ultra_fast").validated()
        val balanced = GenerationConfig.forMode("balanced").validated()
        val highQuality = GenerationConfig.forMode("high_quality").validated()

        assertEquals(2, ultraFast.threads)
        assertEquals(512, ultraFast.contextTokens)
        assertEquals(48, ultraFast.maxTokens)
        assertEquals(1, ultraFast.conversationTurns)
        assertEquals(3, balanced.threads)
        assertEquals(1_024, balanced.contextTokens)
        assertEquals(96, balanced.maxTokens)
        assertEquals(128, balanced.promptBatchSize)
        assertEquals(0.6f, balanced.temperature)
        assertEquals(4, highQuality.threads)
        assertEquals(2_048, highQuality.contextTokens)
        assertEquals(192, highQuality.maxTokens)
    }

    @Test
    fun legacyProfilesMapToCompatibleNewLimits() {
        val battery = GenerationConfig.forMode("battery").validated()
        val performance = GenerationConfig.forMode("performance").validated()
        assertEquals("ultra_fast", battery.mode)
        assertEquals(512, battery.contextTokens)
        assertEquals(48, battery.maxTokens)
        assertEquals("high_quality", performance.mode)
        assertEquals(4, performance.threads)
        assertEquals(2_048, performance.contextTokens)
    }

    @Test
    fun unknownProfileFallsBackToBalancedDefaults() {
        val config = GenerationConfig.forMode("not-a-profile").validated()
        assertEquals("balanced", config.mode)
        assertEquals(3, config.threads)
        assertEquals(1_024, config.contextTokens)
        assertEquals(96, config.maxTokens)
    }

    @Test
    fun valuesAreClampedToSafeNativeLimits() {
        val config = GenerationConfig(
            threads = 64,
            contextTokens = 64,
            maxTokens = 50_000,
            promptBatchSize = 4_000,
            temperature = 9.0f,
            topK = 0,
            topP = -1.0f,
            repetitionPenalty = 9.0f,
            conversationTurns = 40
        ).validated()
        assertEquals(4, config.threads)
        assertEquals(512, config.contextTokens)
        assertEquals(256, config.maxTokens)
        assertEquals(512, config.promptBatchSize)
        assertEquals(2.0f, config.temperature)
        assertEquals(1, config.topK)
        assertEquals(0.05f, config.topP)
        assertEquals(1.5f, config.repetitionPenalty)
        assertEquals(8, config.conversationTurns)
    }

    @Test
    fun appSettingsProfilesAndCustomValuesMatchTheEngineConfig() {
        val balanced = AppSettings().generationConfig()
        assertEquals(3, balanced.threads)
        assertEquals(1_024, balanced.contextTokens)
        assertEquals(96, balanced.maxTokens)
        assertEquals(128, balanced.promptBatchSize)
        assertEquals(0.6f, balanced.temperature)
        assertEquals(3, balanced.conversationTurns)

        val ultra = AppSettings.forProfile("ultra_fast").generationConfig()
        assertEquals(2, ultra.threads)
        assertEquals(512, ultra.contextTokens)
        assertEquals(48, ultra.maxTokens)
        assertEquals(1, ultra.conversationTurns)
        assertTrue(ultra.fastResponseMode)

        val quality = AppSettings.forProfile("high_quality").generationConfig()
        assertEquals(4, quality.threads)
        assertEquals(2_048, quality.contextTokens)
        assertEquals(192, quality.maxTokens)
        assertEquals(256, quality.promptBatchSize)
        assertEquals(4, quality.conversationTurns)
        assertFalse(quality.fastResponseMode)

        val custom = AppSettings.forProfile("custom", AppSettings(cpuThreads = 1, contextTokens = 768, maxTokens = 64)).generationConfig()
        assertEquals("custom", custom.mode)
        assertEquals(1, custom.threads)
        assertEquals(768, custom.contextTokens)
        assertEquals(64, custom.maxTokens)
    }

    @Test
    fun lowerBoundsAreAlsoEnforced() {
        val config = GenerationConfig(
            threads = 0,
            contextTokens = 1,
            maxTokens = 1,
            promptBatchSize = 1,
            temperature = 0.0f,
            topK = 200,
            topP = 2.0f,
            repetitionPenalty = 0.0f,
            conversationTurns = -1
        ).validated()
        assertEquals(1, config.threads)
        assertEquals(512, config.contextTokens)
        assertEquals(8, config.maxTokens)
        assertEquals(32, config.promptBatchSize)
        assertEquals(0.05f, config.temperature)
        assertEquals(100, config.topK)
        assertEquals(1.0f, config.topP)
        assertEquals(0.8f, config.repetitionPenalty)
        assertEquals(0, config.conversationTurns)
    }
}

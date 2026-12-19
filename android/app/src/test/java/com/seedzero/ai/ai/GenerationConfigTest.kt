package com.seedzero.ai.ai

import org.junit.Assert.assertEquals
import org.junit.Test

class GenerationConfigTest {
    @Test
    fun profilesUseBoundedThreadAndOutputDefaults() {
        val battery = GenerationConfig.forMode("battery").validated()
        val balanced = GenerationConfig.forMode("balanced").validated()
        val performance = GenerationConfig.forMode("performance").validated()

        assertEquals(2, battery.threads)
        assertEquals(768, battery.contextTokens)
        assertEquals(64, battery.maxTokens)
        assertEquals(3, balanced.threads)
        assertEquals(1_024, balanced.contextTokens)
        assertEquals(128, balanced.maxTokens)
        assertEquals(4, performance.threads)
        assertEquals(2_048, performance.contextTokens)
        assertEquals(256, performance.maxTokens)
    }

    @Test
    fun unknownProfileFallsBackToBalancedDefaults() {
        val config = GenerationConfig.forMode("not-a-profile").validated()
        assertEquals("balanced", config.mode)
        assertEquals(3, config.threads)
        assertEquals(1_024, config.contextTokens)
    }

    @Test
    fun valuesAreClampedToSafeNativeLimits() {
        val config = GenerationConfig(
            threads = 64,
            contextTokens = 64,
            maxTokens = 50_000,
            temperature = 9.0f,
            topK = 0,
            topP = -1.0f,
            repetitionPenalty = 9.0f
        ).validated()
        assertEquals(4, config.threads)
        assertEquals(512, config.contextTokens)
        assertEquals(256, config.maxTokens)
        assertEquals(2.0f, config.temperature)
        assertEquals(1, config.topK)
        assertEquals(0.05f, config.topP)
        assertEquals(1.5f, config.repetitionPenalty)
    }

    @Test
    fun lowerBoundsAreAlsoEnforced() {
        val config = GenerationConfig(
            threads = 0,
            contextTokens = 1,
            maxTokens = 1,
            temperature = 0.0f,
            topK = 200,
            topP = 2.0f,
            repetitionPenalty = 0.0f
        ).validated()
        assertEquals(1, config.threads)
        assertEquals(512, config.contextTokens)
        assertEquals(16, config.maxTokens)
        assertEquals(0.05f, config.temperature)
        assertEquals(100, config.topK)
        assertEquals(1.0f, config.topP)
        assertEquals(0.8f, config.repetitionPenalty)
    }
}

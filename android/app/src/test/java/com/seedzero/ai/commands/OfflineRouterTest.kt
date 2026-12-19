package com.seedzero.ai.commands

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineRouterTest {
    @Test
    fun normalizesCommonTyposAndCasualText() {
        assertEquals("what is your name", TextNormalizer.normalize("Wat is your name?"))
        assertEquals("please you and want to", TextNormalizer.normalize("pls u nd wanna"))
        assertEquals("do not turn on flashlight", TextNormalizer.normalize("Don't turn on flashlight"))
        assertEquals("do not turn on flashlight", TextNormalizer.normalize("Don’t turn on flashlight"))
    }

    @Test
    fun localIdentityIsStableAndSeparatesAppFromModel() {
        val reply = AssistantIdentity.answer("Hey NOVA, wat is your name?", "", null)
        assertTrue(reply.orEmpty().contains("NOVA"))
        assertTrue(reply.orEmpty().contains("SEED ZERO"))
        assertFalse(reply.orEmpty().contains("Anthropic", ignoreCase = true))
        assertNull(AssistantIdentity.answer("Hello there", "", null))

        val creator = AssistantIdentity.answer("Who created you?", "Ari", "Qwen2.5 1.5B")
        assertTrue(creator.orEmpty().contains("Ari"))
        assertTrue(creator.orEmpty().contains("Qwen2.5 1.5B"))
        assertTrue(creator.orEmpty().contains("separate", ignoreCase = true))
    }

    @Test
    fun emergencyAndPendingConfirmationPatternsAreExplicit() {
        assertTrue(TextNormalizer.isEmergencyStop("Stop generation"))
        assertTrue(TextNormalizer.isAffirmative("Yes, please"))
        assertTrue(TextNormalizer.isNegative("No"))
        assertFalse(TextNormalizer.isAffirmative("What if yes?"))
    }

    @Test
    fun greetingsAndSmallTalkDoNotNeedModelInference() {
        assertEquals("You're welcome.", OfflineConversationEngine.answer("Thank you"))
        assertEquals("I'm here and ready to help.", OfflineConversationEngine.answer("How are you?"))
        assertTrue(OfflineConversationEngine.answer("Hello").orEmpty().contains("help"))
        assertTrue(OfflineConversationEngine.answer("Hello", "Hello! What can I help with?").orEmpty().contains("again"))
    }
}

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

    @Test
    fun nativeMathHandlesTyposPercentagesDecimalsAndClarificationWithoutInference() {
        assertEquals("4", MathEngine.answer("Wats 2 plus 2"))
        assertEquals("50", MathEngine.answer("Wat is 10 times 5"))
        assertEquals("100", MathEngine.answer("20 percent of 500"))
        assertEquals("2", MathEngine.answer("(2.5 + 1.5) / 2"))
        assertTrue(MathEngine.answer("Wats 2 plus w").orEmpty().contains("variable"))
        assertEquals("Division by zero is undefined.", MathEngine.answer("10 divided by 0"))
        assertNull(MathEngine.answer("What if 2 plus 2?"))
        assertEquals("3.106855961 miles", MathEngine.answer("Convert 5 km to miles"))
    }

    @Test
    fun mathParserRejectsOversizedAndDeepExpressionsBeforeRecursiveParsing() {
        assertTrue(MathEngine.answer("1+".repeat(65) + "1").orEmpty().contains("too many parts"))
        val deeplyNested = "(".repeat(70) + "1" + ")".repeat(70)
        assertTrue(MathEngine.answer(deeplyNested).orEmpty().contains("nested parentheses"))
        val oversized = "1+".repeat(300) + "1"
        assertTrue(MathEngine.answer(oversized).orEmpty().contains("too long"))
        assertTrue(MathEngine.answer("what is " + " ".repeat(9_000) + "1+1").orEmpty().contains("too long"))
    }

    @Test
    fun quotedCommandTextDoesNotConfirmOrExecute() {
        assertFalse(TextNormalizer.isAffirmative("\\"yes\\""))
        assertFalse(TextNormalizer.isEmergencyStop("'stop generation'"))
        assertTrue(TextNormalizer.isHypotheticalOrNegative("Please say \\\"open camera\\\""))
    }
}

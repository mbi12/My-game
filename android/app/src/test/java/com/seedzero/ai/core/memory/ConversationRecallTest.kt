package com.seedzero.ai.core.memory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationRecallTest {

    private val history = listOf(
        RecallEntry(
            1L,
            10L,
            "user",
            "Wha is the capital of France"
        ),
        RecallEntry(
            2L,
            10L,
            "assistant",
            "The capital of France is Paris."
        ),
        RecallEntry(
            3L,
            10L,
            "user",
            "What country were we just talking about?"
        ),
        RecallEntry(
            4L,
            10L,
            "assistant",
            "We were talking about the United States."
        ),
        RecallEntry(
            5L,
            99L,
            "user",
            "This belongs to another conversation."
        )
    )

    private fun answer(
        intent: RecallIntent,
        currentId: Long = 6L
    ): RecallResult {
        return ConversationRecall.answer(
            intent,
            10L,
            currentId,
            history.asSequence()
        )
    }

    @Test
    fun retrievesExactFirstMessage() {
        val result = answer(
            RecallIntent.FIRST_USER_MESSAGE
        )

        assertTrue(result.found)
        assertTrue(
            result.answer.contains(
                "Wha is the capital of France"
            )
        )
        assertEquals(listOf(1L), result.sourceMessageIds)
    }

    @Test
    fun recognizesOriginalRecallFailure() {
        assertEquals(
            RecallIntent.FIRST_USER_QUESTION,
            ConversationRecall.recognize(
                "What was the very first question I asked you? Repeat it exactly."
            )
        )
    }

    @Test
    fun returnsFirstQuestionDespiteTypo() {
        val result = answer(
            RecallIntent.FIRST_USER_QUESTION
        )

        assertTrue(
            result.answer.contains(
                "Wha is the capital of France"
            )
        )
    }

    @Test
    fun ignoresCurrentMessage() {
        val result = answer(
            RecallIntent.PREVIOUS_USER_MESSAGE,
            3L
        )

        assertEquals(listOf(1L), result.sourceMessageIds)
    }

    @Test
    fun separatesConversations() {
        val result = answer(
            RecallIntent.PREVIOUS_USER_MESSAGE
        )

        assertFalse(
            result.answer.contains(
                "another conversation"
            )
        )
        assertEquals(listOf(3L), result.sourceMessageIds)
    }

    @Test
    fun retrievesCountryFromUserEvidence() {
        val result = answer(
            RecallIntent.RECENT_COUNTRY
        )

        assertTrue(result.answer.contains("France"))
        assertFalse(
            result.answer.contains("United States")
        )
    }

    @Test
    fun doesNotInventCountry() {
        val result = ConversationRecall.answer(
            RecallIntent.RECENT_COUNTRY,
            10L,
            6L,
            sequenceOf(
                RecallEntry(
                    1L,
                    10L,
                    "user",
                    "Hello NOVA"
                )
            )
        )

        assertFalse(result.found)
    }

    @Test
    fun recognizesInformalLanguage() {
        assertEquals(
            RecallIntent.PREVIOUS_USER_MESSAGE,
            ConversationRecall.recognize(
                "Wat did i say to u"
            )
        )
    }

    @Test
    fun retrievesAssistantResponse() {
        val result = answer(
            RecallIntent.FIRST_ASSISTANT_MESSAGE
        )

        assertEquals(listOf(2L), result.sourceMessageIds)
    }

    @Test
    fun countsOnlyPriorUserMessages() {
        val result = answer(
            RecallIntent.USER_MESSAGE_COUNT
        )

        assertTrue(result.answer.contains("2 messages"))
    }

    @Test
    fun handlesMissingHistory() {
        val result = ConversationRecall.answer(
            RecallIntent.FIRST_USER_MESSAGE,
            10L,
            1L,
            emptySequence()
        )

        assertFalse(result.found)
    }

    @Test
    fun doesNotCaptureNormalConversation() {
        assertNull(
            ConversationRecall.recognize(
                "Explain how neural networks learn"
            )
        )
    }

    @Test
    fun doesNotCaptureDeviceCommands() {
        assertNull(
            ConversationRecall.recognize(
                "Turn on flash"
            )
        )
    }

    @Test
    fun doesNotTreatNegationAsRecall() {
        assertNull(
            ConversationRecall.recognize(
                "Don't repeat my last message"
            )
        )
    }

    @Test
    fun preservesOriginalSpelling() {
        val result = ConversationRecall.answer(
            RecallIntent.FIRST_USER_MESSAGE,
            10L,
            4L,
            sequenceOf(
                RecallEntry(
                    1L,
                    10L,
                    "user",
                    "Wat is ur name NOVA???"
                )
            )
        )

        assertTrue(
            result.answer.contains(
                "Wat is ur name NOVA???"
            )
        )
    }
}

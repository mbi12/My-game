package com.seedzero.ai.core.memory

import com.seedzero.ai.data.AssistantStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class MemoryCore(
    private val store: AssistantStore
) {
    private val conversationRecall =
        SQLiteConversationRecall(store)

    suspend fun process(
        conversationId: Long,
        currentMessageId: Long,
        userText: String
    ): RecallResult? {

        if (userText.isBlank()) return null

        if (ConversationRecall.recognize(userText) == null) {
            return null
        }

        return withContext(Dispatchers.IO) {
            try {
                conversationRecall.tryAnswer(
                    conversationId = conversationId,
                    currentMessageId = currentMessageId,
                    userText = userText
                )
            } catch (
                exception: android.database.sqlite.SQLiteException
            ) {
                RecallResult(
                    answer = "I couldn't read your conversation history.",
                    found = false
                )
            }
        }
    }
}

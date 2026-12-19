package com.seedzero.ai.core.memory

import com.seedzero.ai.data.AssistantStore

class SQLiteConversationRecall(
    private val store: AssistantStore
) {

    fun tryAnswer(
        conversationId: Long,
        currentMessageId: Long,
        userText: String
    ): RecallResult? {

        val intent = ConversationRecall.recognize(
            userText
        ) ?: return null

        if (conversationId <= 0 || currentMessageId <= 0) {
            return RecallResult(
                answer = "I couldn't verify this conversation.",
                found = false
            )
        }

        return synchronized(store) {

            val db = store.readableDatabase

            val anchorExists = db.rawQuery(
                """
                SELECT 1
                FROM messages
                WHERE id=?
                  AND conversation_id=?
                  AND role='user'
                LIMIT 1
                """.trimIndent(),
                arrayOf(
                    currentMessageId.toString(),
                    conversationId.toString()
                )
            ).use { cursor ->
                cursor.moveToFirst()
            }

            if (!anchorExists) {
                return@synchronized RecallResult(
                    answer = "I couldn't verify the current message.",
                    found = false
                )
            }

            if (intent == RecallIntent.USER_MESSAGE_COUNT) {
                val count = db.rawQuery(
                    """
                    SELECT COUNT(*)
                    FROM messages
                    WHERE conversation_id=?
                      AND id<?
                      AND role='user'
                      AND TRIM(content)<>''
                    """.trimIndent(),
                    arrayOf(
                        conversationId.toString(),
                        currentMessageId.toString()
                    )
                ).use { cursor ->
                    if (cursor.moveToFirst()) {
                        cursor.getLong(0)
                    } else {
                        0L
                    }
                }

                return@synchronized RecallResult(
                    answer = "You sent $count messages before this one.",
                    found = true
                )
            }

            val first = intent == RecallIntent.FIRST_USER_MESSAGE ||
                intent == RecallIntent.FIRST_ASSISTANT_MESSAGE ||
                intent == RecallIntent.FIRST_USER_QUESTION

            val role = when (intent) {
                RecallIntent.FIRST_ASSISTANT_MESSAGE,
                RecallIntent.PREVIOUS_ASSISTANT_MESSAGE ->
                    "assistant"

                else -> "user"
            }

            val needsScan =
                intent == RecallIntent.FIRST_USER_QUESTION ||
                intent == RecallIntent.PREVIOUS_TOPIC ||
                intent == RecallIntent.RECENT_COUNTRY

            // ORDER BY is selected only from internal constants.
            // User-provided values are always bound parameters.

            val direction = if (first) "ASC" else "DESC"
            val limit = if (needsScan) "" else "LIMIT 1"

            val sql = """
                SELECT id,conversation_id,role,content
                FROM messages
                WHERE conversation_id=?
                  AND id<?
                  AND role=?
                  AND TRIM(content)<>''
                ORDER BY id $direction
                $limit
            """.trimIndent()

            db.rawQuery(
                sql,
                arrayOf(
                    conversationId.toString(),
                    currentMessageId.toString(),
                    role
                )
            ).use { cursor ->

                var selected: RecallEntry? = null

                while (cursor.moveToNext()) {

                    val entry = RecallEntry(
                        id = cursor.getLong(0),
                        conversationId = cursor.getLong(1),
                        role = cursor.getString(2),
                        content = cursor.getString(3)
                    )

                    if (entry.content.isBlank()) continue

                    val accept = when (intent) {

                        RecallIntent.FIRST_USER_QUESTION ->
                            ConversationRecall.isQuestion(
                                entry.content
                            )

                        RecallIntent.PREVIOUS_TOPIC,
                        RecallIntent.RECENT_COUNTRY ->
                            ConversationRecall.recognize(
                                entry.content
                            ) == null

                        else -> true
                    }

                    if (accept) {
                        selected = entry
                        break
                    }
                }

                ConversationRecall.answer(
                    intent = intent,
                    conversationId = conversationId,
                    currentMessageId = currentMessageId,
                    entries = selected
                        ?.let { sequenceOf(it) }
                        ?: emptySequence()
                )
            }
        }
    }
}

package com.seedzero.ai.core.memory

import android.database.sqlite.SQLiteException
import com.seedzero.ai.data.AssistantStore
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class LifelongMemoryResult(
    val answer: String,
    val method: String,
    val found: Boolean,
    val changed: Boolean = false,
    val sourceMessageId: Long? = null
)

class LifelongMemoryEngine(
    private val store: AssistantStore
) {

    private val facts = PersonalFactStore(store)

    suspend fun process(
        conversationId: Long,
        currentMessageId: Long,
        userText: String,
        memoryEnabled: Boolean,
        privateMode: Boolean,
        // NOVA integration addition: re-checked immediately before a write so that disabling
        // personal memory cancels a learning operation that is still in flight.
        canWrite: () -> Boolean = { true }
    ): LifelongMemoryResult? {

        val request = PersonalFactParser.parse(
            userText
        ) ?: return null

        if (privateMode) {

            return LifelongMemoryResult(
                answer =
                    "Personal memory isn't available " +
                    "in private mode.",
                method = "LIFELONG_MEMORY_PRIVATE",
                found = false
            )
        }

        if (!memoryEnabled) {

            return LifelongMemoryResult(
                answer =
                    "Personal memory is turned off. " +
                    "Enable it in settings if you'd " +
                    "like me to remember personal facts.",
                method = "LIFELONG_MEMORY_DISABLED",
                found = false
            )
        }

        return withContext(Dispatchers.IO) {

            try {

                val validAnchor = synchronized(store) {

                    store.readableDatabase.rawQuery(
                        """
                        SELECT content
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

                        cursor.moveToFirst() &&
                            cursor.getString(0).trim() ==
                                userText.trim()
                    }
                }

                if (!validAnchor) {

                    return@withContext LifelongMemoryResult(
                        answer =
                            "I couldn't verify that message.",
                        method =
                            "LIFELONG_MEMORY_INVALID_ANCHOR",
                        found = false
                    )
                }

                when (request.operation) {

                    PersonalFactOperation.SAVE ->
                        remember(
                            request,
                            conversationId,
                            currentMessageId,
                            userText,
                            canWrite
                        )

                    PersonalFactOperation.CURRENT ->
                        recallCurrent(request)

                    PersonalFactOperation.PREVIOUS ->
                        recallPrevious(request)
                }

            } catch (error: SQLiteException) {

                LifelongMemoryResult(
                    answer =
                        "I couldn't access my saved " +
                        "memory right now. Please " +
                        "try again.",
                    method = "LIFELONG_MEMORY_ERROR",
                    found = false
                )
            }
        }
    }

    private fun remember(
        request: PersonalFactRequest,
        conversationId: Long,
        messageId: Long,
        originalText: String,
        canWrite: () -> Boolean
    ): LifelongMemoryResult {

        // Re-checked at write time: a setting change must invalidate a pending save.
        if (!canWrite()) {

            return LifelongMemoryResult(
                answer =
                    "Personal memory was turned off " +
                    "before that could be saved, so I " +
                    "didn't store it.",
                method = "LIFELONG_MEMORY_DISABLED",
                found = false
            )
        }

        val result = facts.save(
            request = request,
            conversationId = conversationId,
            messageId = messageId,
            originalText = originalText
        )

        val value = requireNotNull(request.value)

        val response = when (result.status) {

            FactSaveStatus.CREATED ->
                "I'll remember that your " +
                    "${request.label} is $value."

            FactSaveStatus.UPDATED ->
                "Got it. I've updated your " +
                    "${request.label} to $value."

            FactSaveStatus.UNCHANGED ->
                "I remember. Your " +
                    "${request.label} is $value."

            FactSaveStatus.ALREADY_PROCESSED ->
                "I've already saved that."

            FactSaveStatus.HISTORICAL ->
                "I've saved that as an earlier preference."

            FactSaveStatus.INVALID_SOURCE ->
                "I couldn't verify that message, " +
                    "so I didn't save it."
        }

        val successful =
            result.status != FactSaveStatus.INVALID_SOURCE

        return LifelongMemoryResult(
            answer = response,

            method = if (successful) {
                "LOCAL_LIFELONG_MEMORY_WRITE"
            } else {
                "LOCAL_LIFELONG_MEMORY_REJECTED"
            },

            found = successful,

            changed =
                successful &&
                result.status !=
                    FactSaveStatus.ALREADY_PROCESSED,

            sourceMessageId =
                if (successful) messageId else null
        )
    }

    private fun recallCurrent(
        request: PersonalFactRequest
    ): LifelongMemoryResult {

        val fact = facts.current(request.key)

        if (fact == null) {

            return LifelongMemoryResult(
                answer =
                    "I don't know your " +
                    "${request.label} yet. " +
                    "What is it?",

                method =
                    "LOCAL_LIFELONG_MEMORY_MISSING",

                found = false
            )
        }

        return LifelongMemoryResult(
            answer = formatAnswer(fact),
            method = "LOCAL_LIFELONG_MEMORY_RECALL",
            found = true,
            sourceMessageId = fact.sourceMessageId
        )
    }

    private fun recallPrevious(
        request: PersonalFactRequest
    ): LifelongMemoryResult {

        val fact = facts.previous(request.key)

        if (fact == null) {

            return LifelongMemoryResult(
                answer =
                    "I don't have a previous " +
                    "${request.label} recorded.",

                method =
                    "LOCAL_LIFELONG_MEMORY_MISSING",

                found = false
            )
        }

        return LifelongMemoryResult(
            answer =
                "Your previous ${request.label} " +
                "was ${fact.value}.",

            method =
                "LOCAL_LIFELONG_MEMORY_HISTORY",

            found = true,

            sourceMessageId = fact.sourceMessageId
        )
    }

    private fun formatAnswer(
        fact: StoredPersonalFact
    ): String {

        val value = fact.value.trim()

        val commonNouns = setOf(
            "preference.favorite.animal",
            "preference.favorite.color",
            "preference.favorite.fruit",
            "preference.favorite.food",
            "preference.favorite.drink",
            "preference.favorite.flower",
            "preference.favorite.season"
        )

        val displayValue = if (
            fact.key in commonNouns
        ) {
            value.lowercase(Locale.ROOT)
        } else {
            value
        }

        return displayValue.replaceFirstChar {
            if (it.isLowerCase()) {
                it.titlecase(Locale.ROOT)
            } else {
                it.toString()
            }
        } + "."
    }
}

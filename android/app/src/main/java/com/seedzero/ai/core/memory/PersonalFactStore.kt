package com.seedzero.ai.core.memory

import android.content.ContentValues
import android.database.Cursor
import com.seedzero.ai.data.AssistantStore
import java.util.Locale

data class StoredPersonalFact(
    val id: Long,
    val key: String,
    val label: String,
    val value: String,
    val normalizedValue: String,
    val createdAt: Long,
    val sourceMessageId: Long?,
    val sourceConversationId: Long?,
    val originalText: String?,
    val sourceType: String
)

enum class FactSaveStatus {
    CREATED,
    UPDATED,
    UNCHANGED,
    ALREADY_PROCESSED,
    INVALID_SOURCE,
    HISTORICAL
}

data class FactSaveResult(
    val status: FactSaveStatus,
    val previous: StoredPersonalFact? = null
)

class PersonalFactStore(
    private val store: AssistantStore
) {

    private val table = LifelongMemorySchema.TABLE

    private val projection = arrayOf(
        "id",
        "fact_key",
        "label",
        "fact_value",
        "normalized_value",
        "created_at",
        "source_message_id",
        "source_conversation_id",
        "original_text",
        "source_type"
    )

    private val ordering =
        "created_at DESC, id DESC"

    fun current(key: String): StoredPersonalFact? {
        return synchronized(store) {
            currentLocked(key)
        }
    }

    private fun currentLocked(
        key: String
    ): StoredPersonalFact? {

        return store.readableDatabase.query(
            table,
            projection,
            "fact_key=? AND confirmed=1",
            arrayOf(key),
            null,
            null,
            ordering,
            "1"
        ).use { cursor ->

            if (cursor.moveToFirst()) {
                read(cursor)
            } else {
                null
            }
        }
    }

    fun previous(
        key: String
    ): StoredPersonalFact? {

        return synchronized(store) {

            val latest = currentLocked(key)
                ?: return@synchronized null

            store.readableDatabase.query(
                table,
                projection,
                """
                fact_key=? AND confirmed=1
                AND normalized_value<>?
                """.trimIndent(),
                arrayOf(
                    key,
                    latest.normalizedValue
                ),
                null,
                null,
                ordering,
                "1"
            ).use { cursor ->

                if (cursor.moveToFirst()) {
                    read(cursor)
                } else {
                    null
                }
            }
        }
    }

    fun save(
        request: PersonalFactRequest,
        conversationId: Long,
        messageId: Long,
        originalText: String
    ): FactSaveResult {

        require(
            request.operation ==
                PersonalFactOperation.SAVE
        )

        val value = requireNotNull(request.value)

        require(
            PersonalFactParser.parse(originalText)
                == request
        )

        return store.transaction {

            val db = store.writableDatabase

            val createdAt = db.rawQuery(
                """
                SELECT created_at, content
                FROM messages
                WHERE id=?
                AND conversation_id=?
                AND role='user'
                LIMIT 1
                """.trimIndent(),
                arrayOf(
                    messageId.toString(),
                    conversationId.toString()
                )
            ).use { cursor ->

                if (
                    cursor.moveToFirst() &&
                    cursor.getString(1).trim() ==
                        originalText.trim()
                ) {
                    cursor.getLong(0)
                } else {
                    null
                }
            }

            if (createdAt == null) {
                return@transaction FactSaveResult(
                    FactSaveStatus.INVALID_SOURCE
                )
            }

            val alreadyProcessed = db.rawQuery(
                """
                SELECT 1 FROM $table
                WHERE source_message_id=?
                AND fact_key=?
                LIMIT 1
                """.trimIndent(),
                arrayOf(
                    messageId.toString(),
                    request.key
                )
            ).use {
                it.moveToFirst()
            }

            if (alreadyProcessed) {
                return@transaction FactSaveResult(
                    FactSaveStatus.ALREADY_PROCESSED
                )
            }

            val existing = currentLocked(request.key)
            val normalized = normalize(value)

            val data = ContentValues().apply {

                put("fact_key", request.key)
                put("label", request.label)
                put("fact_value", value)
                put("normalized_value", normalized)
                put("source_type", "USER_STATEMENT")
                put("source_message_id", messageId)
                put("source_conversation_id", conversationId)
                put("original_text", originalText)
                put("created_at", createdAt)
                put("confirmed", 1)
            }

            db.insertOrThrow(
                table,
                null,
                data
            )

            store.clearPromptContexts()

            val status = when {

                existing == null ->
                    FactSaveStatus.CREATED

                existing.createdAt > createdAt ->
                    FactSaveStatus.HISTORICAL

                existing.normalizedValue == normalized ->
                    FactSaveStatus.UNCHANGED

                else ->
                    FactSaveStatus.UPDATED
            }

            FactSaveResult(
                status = status,
                previous = existing
            )
        }
    }

    fun correctValue(
        key: String,
        newValue: String
    ): Boolean {

        return store.transaction {

            val existing = currentLocked(key)
                ?: return@transaction false

            val statement =
                "My ${existing.label} is ${newValue.trim()}"

            val parsed =
                PersonalFactParser.parse(statement)
                    ?: return@transaction false

            if (
                parsed.operation != PersonalFactOperation.SAVE ||
                parsed.key != key
            ) {
                return@transaction false
            }

            val value = parsed.value
                ?: return@transaction false

            val data = ContentValues().apply {

                put("fact_key", existing.key)
                put("label", existing.label)
                put("fact_value", value)
                put("normalized_value", normalize(value))
                put("source_type", "USER_EDIT")
                putNull("source_message_id")
                putNull("source_conversation_id")
                putNull("original_text")
                put("created_at", System.currentTimeMillis())
                put("confirmed", 1)
            }

            store.writableDatabase.insertOrThrow(
                table,
                null,
                data
            )

            store.clearPromptContexts()

            true
        }
    }

    fun history(
        key: String,
        limit: Int = 50
    ): List<StoredPersonalFact> {

        return synchronized(store) {

            val results =
                mutableListOf<StoredPersonalFact>()

            store.readableDatabase.query(
                table,
                projection,
                "fact_key=? AND confirmed=1",
                arrayOf(key),
                null,
                null,
                ordering,
                limit.coerceIn(1, 200).toString()
            ).use { cursor ->

                while (cursor.moveToNext()) {
                    results.add(read(cursor))
                }
            }

            results
        }
    }

    fun latestFacts(
        limit: Int = 100
    ): List<StoredPersonalFact> {

        return synchronized(store) {

            val results =
                mutableListOf<StoredPersonalFact>()

            val sql = """
                SELECT
                    f.id,
                    f.fact_key,
                    f.label,
                    f.fact_value,
                    f.normalized_value,
                    f.created_at,
                    f.source_message_id,
                    f.source_conversation_id,
                    f.original_text,
                    f.source_type
                FROM seed_personal_facts f
                WHERE f.confirmed=1
                AND f.id=(
                    SELECT p.id
                    FROM seed_personal_facts p
                    WHERE p.fact_key=f.fact_key
                    AND p.confirmed=1
                    ORDER BY p.created_at DESC,p.id DESC
                    LIMIT 1
                )
                ORDER BY f.created_at DESC,f.id DESC
                LIMIT ?
            """.trimIndent()

            store.readableDatabase.rawQuery(
                sql,
                arrayOf(
                    limit.coerceIn(1, 200).toString()
                )
            ).use { cursor ->

                while (cursor.moveToNext()) {
                    results.add(read(cursor))
                }
            }

            results
        }
    }

    fun forgetFact(
        key: String
    ): Int {

        return store.transaction {

            val deleted =
                store.writableDatabase.delete(
                    table,
                    "fact_key=?",
                    arrayOf(key)
                )

            if (deleted > 0) {
                store.clearPromptContexts()
            }

            deleted
        }
    }

    fun forgetAll(): Int {

        return store.transaction {

            val deleted =
                store.writableDatabase.delete(
                    table,
                    null,
                    null
                )

            if (deleted > 0) {
                store.clearPromptContexts()
            }

            deleted
        }
    }

    private fun normalize(
        value: String
    ): String {

        return value
            .lowercase(Locale.ROOT)
            .trim()
            .replace(Regex("\\s+"), " ")
            .replace(
                Regex("^(?:a|an|the)\\s+"),
                ""
            )
    }

    private fun read(
        cursor: Cursor
    ): StoredPersonalFact {

        return StoredPersonalFact(
            id = cursor.getLong(0),
            key = cursor.getString(1),
            label = cursor.getString(2),
            value = cursor.getString(3),
            normalizedValue = cursor.getString(4),
            createdAt = cursor.getLong(5),

            sourceMessageId =
                if (cursor.isNull(6)) null
                else cursor.getLong(6),

            sourceConversationId =
                if (cursor.isNull(7)) null
                else cursor.getLong(7),

            originalText =
                if (cursor.isNull(8)) null
                else cursor.getString(8),

            sourceType = cursor.getString(9)
        )
    }
}

package com.seedzero.ai.core.memory

import com.seedzero.ai.data.AssistantStore

/** A user-visible candidate produced by an owner-initiated scan of their own messages. */
data class PersonalImportCandidate(
    val messageId: Long,
    val conversationId: Long,
    val key: String,
    val label: String,
    val value: String,
    val originalText: String,
    val createdAt: Long
)

private data class SourceMessage(
    val id: Long,
    val conversationId: Long,
    val content: String,
    val createdAt: Long
)

/**
 * Bounded, owner-initiated import of personal statements from existing chats.
 *
 * The scan never runs on its own, never loads the whole database into memory, and never
 * imports anything without per-candidate confirmation.
 */
class PersonalFactImporter(
    private val store: AssistantStore
) {

    private val facts = PersonalFactStore(store)

    fun scanCandidates(
        maxCandidates: Int = 100,
        pageSize: Int = 400,
        maxScannedMessages: Int = 4_000
    ): List<PersonalImportCandidate> {

        val candidates = ArrayList<PersonalImportCandidate>()
        var lastId = 0L
        var scanned = 0

        while (scanned < maxScannedMessages && candidates.size < maxCandidates) {

            val page = store.readableDatabase.rawQuery(
                """
                SELECT id,conversation_id,content,created_at
                FROM messages
                WHERE role='user'
                  AND id>?
                  AND TRIM(content)<>''
                ORDER BY id ASC
                LIMIT ?
                """.trimIndent(),
                arrayOf(lastId.toString(), pageSize.toString())
            ).use { cursor ->

                buildList {
                    while (cursor.moveToNext()) {
                        add(
                            SourceMessage(
                                id = cursor.getLong(0),
                                conversationId = cursor.getLong(1),
                                content = cursor.getString(2),
                                createdAt = cursor.getLong(3)
                            )
                        )
                    }
                }
            }

            if (page.isEmpty()) break

            for (message in page) {
                lastId = message.id
                scanned += 1

                val request = PersonalFactParser.parse(message.content) ?: continue
                if (request.operation != PersonalFactOperation.SAVE) continue
                val value = request.value ?: continue

                if (alreadyRecorded(message.id, request.key)) continue

                candidates.add(
                    PersonalImportCandidate(
                        messageId = message.id,
                        conversationId = message.conversationId,
                        key = request.key,
                        label = request.label,
                        value = value,
                        originalText = message.content,
                        createdAt = message.createdAt
                    )
                )

                if (candidates.size >= maxCandidates) break
            }
        }

        return candidates
    }

    /** Imports in message order; earlier messages can never replace a newer confirmed value. */
    fun importSelected(
        candidates: List<PersonalImportCandidate>
    ): Map<FactSaveStatus, Int> {

        val counts = linkedMapOf<FactSaveStatus, Int>()

        for (candidate in candidates.sortedBy { it.messageId }) {

            val request = PersonalFactParser.parse(candidate.originalText) ?: continue
            if (request.operation != PersonalFactOperation.SAVE) continue

            val result = try {
                facts.save(
                    request = request,
                    conversationId = candidate.conversationId,
                    messageId = candidate.messageId,
                    originalText = candidate.originalText
                )
            } catch (_: IllegalArgumentException) {
                continue
            }

            counts[result.status] = (counts[result.status] ?: 0) + 1
        }

        return counts
    }

    private fun alreadyRecorded(messageId: Long, key: String): Boolean =
        store.readableDatabase.rawQuery(
            """
            SELECT 1 FROM ${LifelongMemorySchema.TABLE}
            WHERE source_message_id=? AND fact_key=?
            LIMIT 1
            """.trimIndent(),
            arrayOf(messageId.toString(), key)
        ).use { it.moveToFirst() }
}

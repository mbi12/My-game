package com.seedzero.ai.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.seedzero.ai.commands.TextNormalizer
import com.seedzero.ai.core.memory.LifelongMemorySchema
import org.json.JSONArray
import java.util.Locale

 data class Conversation(
    val id: Long,
    val title: String,
    val createdAt: Long,
    val updatedAt: Long
)

data class ChatMessage(
    val id: Long,
    val conversationId: Long,
    val role: String,
    val content: String,
    val createdAt: Long,
    val feedback: Int = 0,
    val promptContext: String = ""
)

data class MemoryRecord(
    val id: Long,
    val category: String,
    val content: String,
    val source: String,
    val createdAt: Long,
    val updatedAt: Long,
    val confirmed: Boolean,
    val importance: Int
)

data class StoredDocument(
    val id: Long,
    val title: String,
    val text: String,
    val createdAt: Long
)

data class StoredRoutine(
    val id: Long,
    val name: String,
    val commands: List<String>,
    val enabled: Boolean,
    val createdAt: Long,
    val trusted: Boolean = false
)

data class ActionRecord(
    val id: Long,
    val request: String,
    val source: String,
    val result: String,
    val status: String,
    val createdAt: Long
)

/** Small on-device SQLite store. The model file is intentionally stored elsewhere. */
class AssistantStore(context: Context) : SQLiteOpenHelper(context, DATABASE_NAME, null, DATABASE_VERSION) {
    @Volatile private var promptContextRevision = 0L

    init {
        setWriteAheadLoggingEnabled(true)
    }

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
    }

    /** Lock the store before SQLite so prompt-context invalidation cannot race a transaction. */
    @Synchronized
    fun <T> transaction(block: () -> T): T {
        val db = writableDatabase
        db.beginTransaction()
        return try {
            val result = block()
            db.setTransactionSuccessful()
            result
        } finally {
            db.endTransaction()
        }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE conversations (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                title TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL
            )
        """.trimIndent())
        db.execSQL("""
            CREATE TABLE messages (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                conversation_id INTEGER NOT NULL,
                role TEXT NOT NULL,
                content TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                feedback INTEGER NOT NULL DEFAULT 0,
                prompt_context TEXT NOT NULL DEFAULT '',
                FOREIGN KEY(conversation_id) REFERENCES conversations(id) ON DELETE CASCADE
            )
        """.trimIndent())
        db.execSQL("CREATE INDEX messages_conversation_idx ON messages(conversation_id, id)")
        db.execSQL("""
            CREATE TABLE memories (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                category TEXT NOT NULL,
                content TEXT NOT NULL,
                source TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL,
                confirmed INTEGER NOT NULL DEFAULT 0,
                importance INTEGER NOT NULL DEFAULT 1
            )
        """.trimIndent())
        db.execSQL("CREATE INDEX memories_category_idx ON memories(category, updated_at DESC)")
        db.execSQL("""
            CREATE TABLE documents (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                title TEXT NOT NULL,
                content TEXT NOT NULL,
                created_at INTEGER NOT NULL
            )
        """.trimIndent())
        db.execSQL("""
            CREATE TABLE routines (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                name TEXT NOT NULL UNIQUE COLLATE NOCASE,
                commands_json TEXT NOT NULL,
                enabled INTEGER NOT NULL DEFAULT 1,
                created_at INTEGER NOT NULL
            )
        """.trimIndent())
        db.execSQL("""
            CREATE TABLE action_history (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                request TEXT NOT NULL,
                source TEXT NOT NULL,
                result TEXT NOT NULL,
                status TEXT NOT NULL,
                created_at INTEGER NOT NULL
            )
        """.trimIndent())
        // NOVA 5.0 Module 02: additive structured personal knowledge table and indexes.
        LifelongMemorySchema.create(db)
        val now = System.currentTimeMillis()
        db.insertOrThrow("conversations", null, ContentValues().apply {
            put("title", "New conversation")
            put("created_at", now)
            put("updated_at", now)
        })
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Additive schema changes only. Never drop learned or personal data.
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE messages ADD COLUMN prompt_context TEXT NOT NULL DEFAULT ''")
        }
        // Module 02 migration is additive only: existing conversations, memories,
        // documents, routines and action history are never dropped.
        if (oldVersion < 3) {
            LifelongMemorySchema.create(db)
        }
    }

    fun newConversation(title: String = "New conversation"): Long {
        val now = System.currentTimeMillis()
        return writableDatabase.insertOrThrow("conversations", null, ContentValues().apply {
            put("title", safeText(title, 100).ifBlank { "New conversation" })
            put("created_at", now)
            put("updated_at", now)
        })
    }

    fun ensureConversation(): Long {
        listConversations().firstOrNull()?.let { return it.id }
        return newConversation()
    }

    fun listConversations(): List<Conversation> = readableDatabase.rawQuery(
        "SELECT id,title,created_at,updated_at FROM conversations ORDER BY updated_at DESC,id DESC LIMIT 200",
        null
    ).use { cursor ->
        buildList {
            while (cursor.moveToNext()) add(
                Conversation(cursor.getLong(0), cursor.getString(1), cursor.getLong(2), cursor.getLong(3))
            )
        }
    }

    fun renameConversation(id: Long, title: String) {
        val normalized = safeText(title, 100).ifBlank { "Conversation" }
        writableDatabase.update("conversations", ContentValues().apply {
            put("title", normalized)
            put("updated_at", System.currentTimeMillis())
        }, "id=?", arrayOf(id.toString()))
    }

    @Synchronized
    fun deleteConversation(id: Long) {
        writableDatabase.delete("conversations", "id=?", arrayOf(id.toString()))
        clearPromptContexts()
        if (listConversations().isEmpty()) newConversation()
    }

    fun clearConversationHistory() = transaction {
        writableDatabase.delete("conversations", null, null)
        val now = System.currentTimeMillis()
        writableDatabase.insertOrThrow("conversations", null, ContentValues().apply {
            put("title", "New conversation")
            put("created_at", now)
            put("updated_at", now)
        })
        clearPromptContexts()
    }

    fun messages(conversationId: Long, limit: Int = 80): List<ChatMessage> = readableDatabase.rawQuery(
        "SELECT id,conversation_id,role,content,created_at,feedback,prompt_context FROM messages WHERE conversation_id=? ORDER BY id DESC LIMIT ?",
        arrayOf(conversationId.toString(), limit.coerceIn(1, 200).toString())
    ).use { cursor ->
        buildList {
            while (cursor.moveToNext()) add(
                ChatMessage(
                    cursor.getLong(0), cursor.getLong(1), cursor.getString(2),
                    cursor.getString(3), cursor.getLong(4), cursor.getInt(5), cursor.getString(6)
                )
            )
        }.asReversed()
    }

    fun addMessage(conversationId: Long, role: String, content: String): Long {
        val now = System.currentTimeMillis()
        val id = writableDatabase.insertOrThrow("messages", null, ContentValues().apply {
            put("conversation_id", conversationId)
            put("role", role.take(20))
            put("content", safeText(content, 24_000))
            put("created_at", now)
        })
        writableDatabase.update("conversations", ContentValues().apply { put("updated_at", now) }, "id=?", arrayOf(conversationId.toString()))
        maybeTitleConversation(conversationId, content)
        return id
    }

    @Synchronized
    fun updateMessage(id: Long, content: String) {
        writableDatabase.update("messages", ContentValues().apply {
            put("content", safeText(content, 24_000))
            put("prompt_context", "")
        }, "id=?", arrayOf(id.toString()))
        clearPromptContexts()
    }

    @Synchronized
    fun promptContextRevision(): Long = promptContextRevision

    /** Store retrieval context only if no memory/document edit raced with prompt construction. */
    @Synchronized
    fun setPromptContext(messageId: Long, context: String, expectedRevision: Long): Boolean {
        if (expectedRevision != promptContextRevision) return false
        val updated = writableDatabase.update("messages", ContentValues().apply {
            put("prompt_context", safeText(context, 2_000))
        }, "id=? AND role='user'", arrayOf(messageId.toString()))
        return updated > 0
    }

    @Synchronized
    fun clearPromptContexts() {
        promptContextRevision++
        writableDatabase.execSQL("UPDATE messages SET prompt_context='' WHERE prompt_context!=''")
    }

    @Synchronized
    fun deleteMessage(id: Long) {
        writableDatabase.delete("messages", "id=?", arrayOf(id.toString()))
        clearPromptContexts()
    }

    fun setFeedback(messageId: Long, feedback: Int) {
        writableDatabase.update("messages", ContentValues().apply { put("feedback", feedback.coerceIn(-1, 1)) }, "id=?", arrayOf(messageId.toString()))
    }

    private fun maybeTitleConversation(conversationId: Long, content: String) {
        val title = safeText(content, 48).replace('\n', ' ').trim().ifBlank { return }
        writableDatabase.execSQL(
            "UPDATE conversations SET title=?, updated_at=? WHERE id=? AND title='New conversation'",
            arrayOf(title, System.currentTimeMillis(), conversationId)
        )
    }

    @Synchronized
    fun addMemory(
        category: String,
        content: String,
        source: String = "conversation",
        confirmed: Boolean = false,
        importance: Int = 1
    ): Long {
        val value = safeText(content, 2_000).trim()
        require(value.isNotBlank()) { "Memory cannot be empty." }
        val now = System.currentTimeMillis()
        val id = writableDatabase.insertOrThrow("memories", null, ContentValues().apply {
            put("category", category.take(40).ifBlank { "knowledge" })
            put("content", value)
            put("source", source.take(80))
            put("created_at", now)
            put("updated_at", now)
            put("confirmed", if (confirmed) 1 else 0)
            put("importance", importance.coerceIn(1, 5))
        })
        clearPromptContexts()
        return id
    }

    @Synchronized
    fun updateMemory(id: Long, category: String, content: String, confirmed: Boolean) {
        val value = safeText(content, 2_000).trim()
        require(value.isNotBlank())
        writableDatabase.update("memories", ContentValues().apply {
            put("category", category.take(40))
            put("content", value)
            put("updated_at", System.currentTimeMillis())
            put("confirmed", if (confirmed) 1 else 0)
        }, "id=?", arrayOf(id.toString()))
        clearPromptContexts()
    }

    @Synchronized
    fun deleteMemory(id: Long) {
        writableDatabase.delete("memories", "id=?", arrayOf(id.toString()))
        clearPromptContexts()
    }

    @Synchronized
    fun clearMemories(category: String? = null) {
        if (category.isNullOrBlank()) writableDatabase.delete("memories", null, null)
        else writableDatabase.delete("memories", "category=?", arrayOf(category))
        clearPromptContexts()
    }

    fun memories(limit: Int = 500): List<MemoryRecord> = readableDatabase.rawQuery(
        "SELECT id,category,content,source,created_at,updated_at,confirmed,importance FROM memories ORDER BY importance DESC,updated_at DESC LIMIT ?",
        arrayOf(limit.coerceIn(1, 2_000).toString())
    ).use { cursor ->
        buildList {
            while (cursor.moveToNext()) add(memoryFrom(cursor))
        }
    }

    fun relevantMemories(query: String, limit: Int = 5): List<MemoryRecord> {
        val queryTerms = terms(query)
        if (queryTerms.isEmpty()) return emptyList()
        return memories().mapNotNull { memory ->
            val memoryTerms = terms(memory.content)
            val overlap = queryTerms.count { it in memoryTerms }
            if (overlap == 0) null else memory to (overlap.toDouble() / queryTerms.size + memory.importance * 0.025)
        }.sortedByDescending { it.second }.take(limit).map { it.first }
    }

    /** Returns only exact positive examples explicitly imported/taught by the user. */
    fun findTaughtResponse(query: String): String? {
        val normalizedQuery = TextNormalizer.normalize(query)
        if (normalizedQuery.isBlank()) return null
        val pattern = Regex("(?is)^when asked [\\\"“](.+?)[\\\"”], answer:\\s*(.+?)\\s*$")
        return memories(limit = 2_000)
            .asSequence()
            .filter { it.confirmed && !it.category.equals("correction", ignoreCase = true) }
            .mapNotNull { memory ->
                val match = pattern.matchEntire(memory.content) ?: return@mapNotNull null
                val taughtQuestion = TextNormalizer.normalize(match.groupValues[1])
                val response = match.groupValues[2].trim()
                if (taughtQuestion == normalizedQuery && response.isNotBlank()) response else null
            }
            .firstOrNull()
    }

    /** Deterministic retrieval for personal questions that should work with no model loaded. */
    fun answerPersonalQuestion(query: String): String? {
        val text = TextNormalizer.normalize(query)
        val nameQuestions = setOf("what is my name", "do you know my name", "can you tell me my name", "what did i tell you my name was")
        val personal = memories(limit = 2_000).filter { it.confirmed && it.category.equals("personal", ignoreCase = true) }
        if (text in nameQuestions) {
            val name = personal.asSequence().mapNotNull { memory ->
                val patterns = listOf(
                    Regex("(?i)\\bmy name is\\s+([^.!?;]+)"),
                    Regex("(?i)\\bcall me\\s+([^.!?;]+)"),
                    Regex("(?i)\\bthe user's name is\\s+([^.!?;]+)")
                )
                patterns.firstNotNullOfOrNull { it.find(memory.content)?.groupValues?.get(1)?.trim() }
            }.firstOrNull { it.isNotBlank() }
            return name?.let { "Your name is $it." } ?: "I don't have your name saved yet. You can say “Remember my name is …” and confirm the memory."
        }
        if (text in setOf("what do you remember about me", "what do you know about me", "tell me what you remember about me")) {
            val facts = personal.take(3).map { it.content }
            return if (facts.isEmpty()) "I don't have any confirmed personal memories saved yet."
            else "Here are the personal memories saved on this device: ${facts.joinToString("; ")}."
        }
        if (text in setOf("what do i like", "what are my preferences", "what do i prefer")) {
            val preferences = personal.filter { Regex("(?i)\\b(i like|i prefer|i enjoy)\\b").containsMatchIn(it.content) }.take(3)
            return if (preferences.isEmpty()) "I don't have a confirmed preference saved for you yet."
            else "Your saved preference${if (preferences.size == 1) " is" else "s are"}: ${preferences.joinToString("; ") { it.content }}."
        }
        return null
    }

    /** Narrow local facts/document answers; unrelated memories are never dumped into the reply. */
    fun answerRelevantLocalKnowledge(query: String): String? {
        val text = TextNormalizer.normalize(query)
        val asksSaved = text.startsWith("what did i teach you about ") ||
            text.startsWith("what do you remember about ") ||
            text.startsWith("what did i save about ")
        val asksDocuments = text.startsWith("what do my documents say about ") ||
            text.startsWith("search my documents for ")
        if (!asksSaved && !asksDocuments) return null
        val topic = when {
            asksSaved -> text.substringAfterLast(" about ").trim()
            else -> text.substringAfterLast(" about ").trim().ifBlank { text.substringAfterLast(" for ").trim() }
        }
        if (topic.isBlank()) return null
        if (asksSaved) {
            val facts = relevantMemories(topic, 3).filterNot { it.category.equals("correction", ignoreCase = true) }
            return facts.takeIf { it.isNotEmpty() }?.joinToString(" ") { "From local memory: ${it.content}" }
        }
        val passages = relevantPassages(topic, 2)
        return passages.takeIf { it.isNotEmpty() }?.joinToString(" ") { (title, passage) -> "From $title: $passage" }
    }

    private fun memoryFrom(cursor: android.database.Cursor) = MemoryRecord(
        cursor.getLong(0), cursor.getString(1), cursor.getString(2), cursor.getString(3),
        cursor.getLong(4), cursor.getLong(5), cursor.getInt(6) == 1, cursor.getInt(7)
    )

    @Synchronized
    fun addDocument(title: String, text: String): Long {
        require(text.length <= MAX_DOCUMENT_CHARS) { "Documents are limited to 250,000 characters." }
        val normalized = safeText(text, MAX_DOCUMENT_CHARS)
        require(normalized.isNotBlank()) { "The document has no text." }
        val totals = readableDatabase.rawQuery("SELECT COUNT(*), COALESCE(SUM(LENGTH(content)),0) FROM documents", null).use { cursor ->
            if (cursor.moveToFirst()) cursor.getInt(0) to cursor.getLong(1) else 0 to 0L
        }
        require(totals.first < MAX_DOCUMENT_COUNT) { "NOVA stores up to $MAX_DOCUMENT_COUNT text documents. Delete one before importing another." }
        require(totals.second + normalized.length <= MAX_TOTAL_DOCUMENT_CHARS) { "The local document text limit is $MAX_TOTAL_DOCUMENT_CHARS characters. Delete documents before importing more." }
        val id = writableDatabase.insertOrThrow("documents", null, ContentValues().apply {
            put("title", safeText(title, 120).ifBlank { "Imported document" })
            put("content", normalized)
            put("created_at", System.currentTimeMillis())
        })
        clearPromptContexts()
        return id
    }

    fun documents(): List<StoredDocument> = readableDatabase.rawQuery(
        "SELECT id,title,content,created_at FROM documents ORDER BY created_at DESC LIMIT 100",
        null
    ).use { cursor ->
        buildList {
            while (cursor.moveToNext()) add(StoredDocument(cursor.getLong(0), cursor.getString(1), cursor.getString(2), cursor.getLong(3)))
        }
    }

    @Synchronized
    fun deleteDocument(id: Long) {
        writableDatabase.delete("documents", "id=?", arrayOf(id.toString()))
        clearPromptContexts()
    }

    fun relevantPassages(query: String, limit: Int = 3): List<Pair<String, String>> {
        val queryTerms = terms(query)
        if (queryTerms.isEmpty()) return emptyList()
        return documents().flatMap { doc ->
            splitPassages(doc.text).map { passage ->
                val words = terms(passage)
                val overlap = queryTerms.count { it in words }
                Triple(doc.title, passage, overlap.toDouble() / queryTerms.size)
            }
        }.filter { it.third > 0.0 }
            .sortedByDescending { it.third }
            .take(limit)
            .map { it.first to it.second }
    }

    fun saveRoutine(name: String, commands: List<String>): Long {
        val normalizedName = safeText(name, 64).trim()
        require(normalizedName.isNotBlank()) { "Routine name is required." }
        require(commands.size in 1..8) { "A routine must have between one and eight steps." }
        val cleanCommands = commands.map { safeText(it, 300).trim() }
        require(cleanCommands.all { it.isNotBlank() })
        val now = System.currentTimeMillis()
        val values = ContentValues().apply {
            put("name", normalizedName)
            put("commands_json", JSONArray(cleanCommands).toString())
            put("enabled", 1)
            put("created_at", now)
        }
        val db = writableDatabase
        val exists = db.rawQuery("SELECT 1 FROM routines WHERE name=? COLLATE NOCASE", arrayOf(normalizedName)).use { it.moveToFirst() }
        require(!exists) { "A routine with this name already exists. Delete it before creating a replacement." }
        return db.insertOrThrow("routines", null, values)
    }

    fun routines(): List<StoredRoutine> = readableDatabase.rawQuery(
        "SELECT id,name,commands_json,enabled,created_at FROM routines ORDER BY name COLLATE NOCASE",
        null
    ).use { cursor ->
        buildList {
            while (cursor.moveToNext()) {
                val array = JSONArray(cursor.getString(2))
                val commands = buildList { for (i in 0 until array.length()) add(array.optString(i)) }
                add(StoredRoutine(cursor.getLong(0), cursor.getString(1), commands, cursor.getInt(3) == 1, cursor.getLong(4)))
            }
        }
    }

    fun deleteRoutine(id: Long) {
        writableDatabase.delete("routines", "id=?", arrayOf(id.toString()))
    }

    fun setRoutineEnabled(id: Long, enabled: Boolean) {
        writableDatabase.update("routines", ContentValues().apply { put("enabled", if (enabled) 1 else 0) }, "id=?", arrayOf(id.toString()))
    }

    fun findRoutine(name: String): StoredRoutine? = routines().firstOrNull { it.enabled && it.name.equals(name.trim(), ignoreCase = true) }

    fun logAction(request: String, source: String, result: String, status: String): Long =
        writableDatabase.insertOrThrow("action_history", null, ContentValues().apply {
            put("request", safeText(request, 500))
            put("source", source.take(40))
            put("result", safeText(result, 1_000))
            put("status", status.take(30))
            put("created_at", System.currentTimeMillis())
        })

    fun actionHistory(limit: Int = 100): List<ActionRecord> = readableDatabase.rawQuery(
        "SELECT id,request,source,result,status,created_at FROM action_history ORDER BY id DESC LIMIT ?",
        arrayOf(limit.coerceIn(1, 500).toString())
    ).use { cursor ->
        buildList {
            while (cursor.moveToNext()) add(ActionRecord(cursor.getLong(0), cursor.getString(1), cursor.getString(2), cursor.getString(3), cursor.getString(4), cursor.getLong(5)))
        }
    }

    fun searchMessages(text: String, limit: Int = 100): List<Pair<Conversation, ChatMessage>> {
        val query = "%${safeText(text, 100)}%"
        if (query == "%%") return emptyList()
        return readableDatabase.rawQuery(
            "SELECT c.id,c.title,c.created_at,c.updated_at,m.id,m.conversation_id,m.role,m.content,m.created_at,m.feedback,m.prompt_context " +
                "FROM messages m JOIN conversations c ON c.id=m.conversation_id WHERE m.content LIKE ? COLLATE NOCASE ORDER BY m.id DESC LIMIT ?",
            arrayOf(query, limit.coerceIn(1, 500).toString())
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val conversation = Conversation(cursor.getLong(0), cursor.getString(1), cursor.getLong(2), cursor.getLong(3))
                    val message = ChatMessage(cursor.getLong(4), cursor.getLong(5), cursor.getString(6), cursor.getString(7), cursor.getLong(8), cursor.getInt(9), cursor.getString(10))
                    add(conversation to message)
                }
            }
        }
    }

    private fun splitPassages(text: String): List<String> {
        val result = ArrayList<String>()
        val sentences = text.replace('\r', ' ').split(Regex("(?<=[.!?])\\s+|\\n{2,}"))
        var current = StringBuilder()
        for (sentence in sentences) {
            val clean = sentence.trim()
            if (clean.isEmpty()) continue
            if (current.isNotEmpty() && current.length + clean.length + 1 > 700) {
                result.add(current.toString())
                current = StringBuilder()
            }
            if (current.isNotEmpty()) current.append(' ')
            current.append(clean.take(700))
        }
        if (current.isNotEmpty()) result.add(current.toString())
        return result
    }

    private fun terms(text: String): Set<String> = Regex("[\\p{L}\\p{N}]{2,}")
        .findAll(text.lowercase(Locale.ROOT))
        .map { it.value }
        .filterNot { it in STOP_WORDS }
        .toSet()

    private fun safeText(value: String?, max: Int): String = value.orEmpty()
        .replace(Regex("[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F\\u007F]"), "")
        .take(max.coerceAtLeast(0))

    companion object {
        private const val DATABASE_NAME = "nova-local.db"
        private const val DATABASE_VERSION = 3
        const val MAX_DOCUMENT_CHARS = 250_000
        const val MAX_DOCUMENT_COUNT = 100
        const val MAX_TOTAL_DOCUMENT_CHARS = 10_000_000
        private val STOP_WORDS = setOf("the", "and", "for", "are", "but", "with", "you", "your", "that", "this", "what", "when", "where", "have", "from", "how", "who", "was", "were", "will", "would", "could", "should", "can", "not", "into", "about", "does", "did", "its", "our", "their")
    }
}

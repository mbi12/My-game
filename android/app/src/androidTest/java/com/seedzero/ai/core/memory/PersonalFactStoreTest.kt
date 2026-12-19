package com.seedzero.ai.core.memory

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.seedzero.ai.data.AssistantStore
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * NOVA 5.0 Module 02 on-device coverage: schema, migration, structured personal knowledge,
 * provenance, retention, ordering, indexing and Module 01 non-regression.
 */
@RunWith(AndroidJUnit4::class)
class PersonalFactStoreTest {

    private lateinit var context: Context
    private lateinit var store: AssistantStore
    private lateinit var facts: PersonalFactStore
    private lateinit var engine: LifelongMemoryEngine
    private lateinit var importer: PersonalFactImporter

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(DATABASE_NAME)
        store = AssistantStore(context)
        facts = PersonalFactStore(store)
        engine = LifelongMemoryEngine(store)
        importer = PersonalFactImporter(store)
    }

    @After
    fun tearDown() {
        store.close()
        context.deleteDatabase(DATABASE_NAME)
    }

    // ---------- helpers ----------

    private fun conversation(): Long = store.newConversation("module02 test")

    private fun user(conversationId: Long, text: String): Long = store.addMessage(conversationId, "user", text)

    private fun assistant(conversationId: Long, text: String): Long = store.addMessage(conversationId, "assistant", text)

    private fun processSave(
        conversationId: Long,
        messageId: Long,
        text: String,
        enabled: Boolean = true,
        privateMode: Boolean = false,
        canWrite: () -> Boolean = { true }
    ): LifelongMemoryResult? = runBlocking {
        engine.process(conversationId, messageId, text, enabled, privateMode, canWrite)
    }

    private fun processQuery(
        conversationId: Long,
        messageId: Long,
        text: String,
        enabled: Boolean = true,
        privateMode: Boolean = false
    ): LifelongMemoryResult? = runBlocking {
        engine.process(conversationId, messageId, text, enabled, privateMode)
    }

    private fun insertRawMessage(conversationId: Long, role: String, content: String, createdAt: Long): Long =
        store.writableDatabase.insertOrThrow(
            "messages",
            null,
            ContentValues().apply {
                put("conversation_id", conversationId)
                put("role", role)
                put("content", content)
                put("created_at", createdAt)
            }
        )

    private fun tableExists(name: String): Boolean =
        store.readableDatabase.rawQuery(
            "SELECT 1 FROM sqlite_master WHERE type='table' AND name=? LIMIT 1",
            arrayOf(name)
        ).use { it.moveToFirst() }

    private fun indexExists(name: String): Boolean =
        store.readableDatabase.rawQuery(
            "SELECT 1 FROM sqlite_master WHERE type='index' AND name=? LIMIT 1",
            arrayOf(name)
        ).use { it.moveToFirst() }

    // ---------- 01 schema ----------

    @Test
    fun freshDatabaseCreatesStructuredKnowledgeSchema() {
        assertEquals(3, store.readableDatabase.version)
        assertTrue(tableExists(LifelongMemorySchema.TABLE))
        assertTrue(indexExists("seed_personal_fact_lookup"))
        assertTrue(indexExists("seed_personal_fact_history"))
        assertTrue(indexExists("seed_personal_fact_once"))
        assertTrue(indexExists("seed_personal_fact_source"))
        assertTrue(indexExists("seed_personal_fact_conversation"))
    }

    // ---------- 02, 03, 04, 31 migration ----------

    @Test
    fun migrationFromVersionTwoPreservesExistingData() {
        store.close()
        createVersionTwoDatabase()

        store = AssistantStore(context)
        facts = PersonalFactStore(store)
        engine = LifelongMemoryEngine(store)
        importer = PersonalFactImporter(store)

        assertEquals(3, store.readableDatabase.version)
        assertTrue(tableExists(LifelongMemorySchema.TABLE))

        // Existing conversation and messages are preserved.
        val conversations = store.listConversations()
        assertTrue(conversations.any { it.title == "kept conversation" })
        val keptId = conversations.first { it.title == "kept conversation" }.id
        assertTrue(store.messages(keptId).any { it.content == "kept message" })

        // Existing generic memories are preserved and still queryable.
        assertTrue(store.memories().any { it.content == "kept memory" })
        assertNotNull(store.answerPersonalQuestion("what do you remember about me"))
    }

    // ---------- 05, 06, 07 ----------

    @Test
    fun savesPersonalPreference() {
        val conversationId = conversation()
        val messageId = user(conversationId, "My favorite animal is a Lion")

        val result = processSave(conversationId, messageId, "My favorite animal is a Lion")

        assertNotNull(result)
        assertEquals("LOCAL_LIFELONG_MEMORY_WRITE", result?.method)
        assertTrue(result?.changed == true)
        assertEquals("a Lion", facts.current("preference.favorite.animal")?.value)
        assertEquals("USER_STATEMENT", facts.current("preference.favorite.animal")?.sourceType)
    }

    @Test
    fun retrievesPreferenceFromAnotherConversation() {
        val first = conversation()
        val saveId = user(first, "My favorite animal is a Lion")
        processSave(first, saveId, "My favorite animal is a Lion")

        val second = conversation()
        val queryId = user(second, "Wats my favorite animal")
        val result = processQuery(second, queryId, "Wats my favorite animal")

        assertEquals("LOCAL_LIFELONG_MEMORY_RECALL", result?.method)
        assertEquals("A lion.", result?.answer)
        assertTrue(result?.found == true)
    }

    @Test
    fun preferenceSurvivesDatabaseReopen() {
        val conversationId = conversation()
        val messageId = user(conversationId, "My favorite animal is a Lion")
        processSave(conversationId, messageId, "My favorite animal is a Lion")

        store.close()
        store = AssistantStore(context)
        facts = PersonalFactStore(store)
        engine = LifelongMemoryEngine(store)

        assertEquals("a Lion", facts.current("preference.favorite.animal")?.value)
    }

    // ---------- 08, 09, 32 ----------

    @Test
    fun updateKeepsPreviousValue() {
        val conversationId = conversation()
        val first = user(conversationId, "My favorite animal is a Lion")
        processSave(conversationId, first, "My favorite animal is a Lion")
        val second = user(conversationId, "Actually, my favorite animal is now a tiger.")
        val update = processSave(conversationId, second, "Actually, my favorite animal is now a tiger.")

        assertEquals("LOCAL_LIFELONG_MEMORY_WRITE", update?.method)
        assertEquals("a tiger", facts.current("preference.favorite.animal")?.value)
        assertEquals("a Lion", facts.previous("preference.favorite.animal")?.value)

        val previousQuestion = user(conversationId, "What was my previous favorite animal?")
        val previous = processQuery(conversationId, previousQuestion, "What was my previous favorite animal?")
        assertEquals("LOCAL_LIFELONG_MEMORY_HISTORY", previous?.method)
        assertTrue(previous?.answer.orEmpty().contains("a Lion"))
    }

    @Test
    fun repeatedIdenticalValueDoesNotHideDistinctHistory() {
        val conversationId = conversation()
        val first = user(conversationId, "My favorite animal is a Lion")
        processSave(conversationId, first, "My favorite animal is a Lion")
        val second = user(conversationId, "My favorite animal is a tiger")
        processSave(conversationId, second, "My favorite animal is a tiger")
        val third = user(conversationId, "My favorite animal is a Tiger")
        val repeat = processSave(conversationId, third, "My favorite animal is a Tiger")

        assertEquals("LOCAL_LIFELONG_MEMORY_WRITE", repeat?.method)
        assertEquals("a tiger", facts.current("preference.favorite.animal")?.value?.lowercase())
        assertEquals("a Lion", facts.previous("preference.favorite.animal")?.value)
    }

    @Test
    fun manualEditPreservesEarlierValues() {
        val conversationId = conversation()
        val first = user(conversationId, "My favorite animal is a Lion")
        processSave(conversationId, first, "My favorite animal is a Lion")

        assertTrue(facts.correctValue("preference.favorite.animal", "a wolf"))

        val current = facts.current("preference.favorite.animal")
        assertEquals("a wolf", current?.value)
        assertEquals("USER_EDIT", current?.sourceType)
        assertNull(current?.sourceMessageId)
        assertEquals("a Lion", facts.previous("preference.favorite.animal")?.value)

        val history = facts.history("preference.favorite.animal")
        assertEquals(2, history.size)
    }

    // ---------- 10, 11, 12, 13 ----------

    @Test
    fun duplicateCallbackDoesNotInsertDuplicateRow() {
        val conversationId = conversation()
        val messageId = user(conversationId, "My favorite animal is a Lion")
        processSave(conversationId, messageId, "My favorite animal is a Lion")
        val repeat = processSave(conversationId, messageId, "My favorite animal is a Lion")

        assertEquals("I've already saved that.", repeat?.answer)
        assertFalse(repeat?.changed ?: true)
        assertEquals(1, facts.history("preference.favorite.animal").size)
    }

    @Test
    fun assistantMessageCannotCreateFact() {
        val conversationId = conversation()
        val assistantId = assistant(conversationId, "My favorite animal is a Lion")
        val result = processSave(conversationId, assistantId, "My favorite animal is a Lion")

        assertEquals("LIFELONG_MEMORY_INVALID_ANCHOR", result?.method)
        assertNull(facts.current("preference.favorite.animal"))
    }

    @Test
    fun missingMessageCannotCreateFact() {
        val conversationId = conversation()
        val result = processSave(conversationId, 999_999L, "My favorite animal is a Lion")

        assertEquals("LIFELONG_MEMORY_INVALID_ANCHOR", result?.method)
        assertNull(facts.current("preference.favorite.animal"))
    }

    @Test
    fun wrongConversationIdIsRejected() {
        val owner = conversation()
        val messageId = user(owner, "My favorite animal is a Lion")
        val other = conversation()

        val result = processSave(other, messageId, "My favorite animal is a Lion")

        assertEquals("LIFELONG_MEMORY_INVALID_ANCHOR", result?.method)
        assertNull(facts.current("preference.favorite.animal"))
    }

    // ---------- 14, 15, 36 ----------

    @Test
    fun disabledMemoryCannotSaveFacts() {
        val conversationId = conversation()
        val messageId = user(conversationId, "My favorite animal is a Lion")
        val result = processSave(conversationId, messageId, "My favorite animal is a Lion", enabled = false)

        assertEquals("LIFELONG_MEMORY_DISABLED", result?.method)
        assertNull(facts.current("preference.favorite.animal"))
    }

    @Test
    fun privateModeCannotReadOrWrite() {
        val conversationId = conversation()
        val messageId = user(conversationId, "My favorite animal is a Lion")
        processSave(conversationId, messageId, "My favorite animal is a Lion")

        val queryId = user(conversationId, "What is my favorite animal?")
        val read = processQuery(conversationId, queryId, "What is my favorite animal?", privateMode = true)
        assertEquals("LIFELONG_MEMORY_PRIVATE", read?.method)

        val writeId = user(conversationId, "My favorite color is blue")
        val write = processSave(conversationId, writeId, "My favorite color is blue", privateMode = true)
        assertEquals("LIFELONG_MEMORY_PRIVATE", write?.method)
        assertNull(facts.current("preference.favorite.color"))
    }

    @Test
    fun disablingLearningCancelsPendingWrite() {
        val conversationId = conversation()
        val messageId = user(conversationId, "My favorite animal is a Lion")

        val result = processSave(
            conversationId,
            messageId,
            "My favorite animal is a Lion",
            canWrite = { false }
        )

        assertEquals("LIFELONG_MEMORY_DISABLED", result?.method)
        assertNull(facts.current("preference.favorite.animal"))
    }

    // ---------- 16, 17, 18, 37: no model involvement ----------

    @Test
    fun personalMemoryWorksWithoutAnyGgufModel() {
        val models = context.filesDir.listFiles()?.filter { it.name.endsWith(".gguf") } ?: emptyList()
        assertTrue("This test expects no GGUF model to be loaded.", models.isEmpty())

        val conversationId = conversation()
        val saveId = user(conversationId, "My favorite animal is a Lion")
        assertEquals("LOCAL_LIFELONG_MEMORY_WRITE", processSave(conversationId, saveId, "My favorite animal is a Lion")?.method)

        val queryId = user(conversationId, "What is my favorite animal?")
        assertEquals("LOCAL_LIFELONG_MEMORY_RECALL", processQuery(conversationId, queryId, "What is my favorite animal?")?.method)

        val unknownId = user(conversationId, "What is my favorite fruit?")
        val unknown = processQuery(conversationId, unknownId, "What is my favorite fruit?")
        assertEquals("LOCAL_LIFELONG_MEMORY_MISSING", unknown?.method)
        assertFalse(unknown?.found ?: true)
    }

    @Test
    fun unknownPreferenceIsHonest() {
        val conversationId = conversation()
        val messageId = user(conversationId, "What is my favorite fruit?")
        val result = processQuery(conversationId, messageId, "What is my favorite fruit?")

        assertEquals("I don't know your favorite fruit yet. What is it?", result?.answer)
        assertEquals("LOCAL_LIFELONG_MEMORY_MISSING", result?.method)
    }

    // ---------- 19, 20 ----------

    @Test
    fun forgettingFactRemovesAllVersions() {
        val conversationId = conversation()
        val first = user(conversationId, "My favorite animal is a Lion")
        processSave(conversationId, first, "My favorite animal is a Lion")
        val second = user(conversationId, "My favorite animal is a tiger")
        processSave(conversationId, second, "My favorite animal is a tiger")

        val removed = facts.forgetFact("preference.favorite.animal")

        assertEquals(2, removed)
        assertNull(facts.current("preference.favorite.animal"))
        assertTrue(facts.history("preference.favorite.animal").isEmpty())
        // Chat messages are stored separately and survive.
        assertTrue(store.messages(conversationId).any { it.content == "My favorite animal is a Lion" })
    }

    @Test
    fun forgettingAllKeepsConversationsAndGenericMemories() {
        val conversationId = conversation()
        store.addMemory("personal", "generic memory kept", confirmed = true)
        val first = user(conversationId, "My favorite animal is a Lion")
        processSave(conversationId, first, "My favorite animal is a Lion")

        val removed = facts.forgetAll()

        assertEquals(1, removed)
        assertTrue(facts.latestFacts().isEmpty())
        assertTrue(store.memories().any { it.content == "generic memory kept" })
        assertTrue(store.listConversations().any { it.id == conversationId })
    }

    // ---------- 21, 22 retention ----------

    @Test
    fun deletingSourceMessageClearsOriginalTextButKeepsValue() {
        val conversationId = conversation()
        val messageId = user(conversationId, "My favorite animal is a Lion")
        processSave(conversationId, messageId, "My favorite animal is a Lion")
        assertEquals("My favorite animal is a Lion", facts.current("preference.favorite.animal")?.originalText)

        store.deleteMessage(messageId)

        val fact = facts.current("preference.favorite.animal")
        assertEquals("a Lion", fact?.value)
        assertNull(fact?.originalText)
        assertNull(fact?.sourceMessageId)
    }

    @Test
    fun deletingSourceConversationClearsOriginalTextButKeepsValue() {
        val conversationId = conversation()
        val messageId = user(conversationId, "My favorite animal is a Lion")
        processSave(conversationId, messageId, "My favorite animal is a Lion")

        store.deleteConversation(conversationId)

        val fact = facts.current("preference.favorite.animal")
        assertEquals("a Lion", fact?.value)
        assertNull(fact?.originalText)
        assertNull(fact?.sourceConversationId)
    }

    // ---------- 23 ----------

    @Test
    fun differentPreferencesStayIndependent() {
        val conversationId = conversation()
        listOf(
            "My favorite color is blue",
            "My favorite food is pizza",
            "My favorite animal is a Lion"
        ).forEach { statement ->
            val id = user(conversationId, statement)
            processSave(conversationId, id, statement)
        }

        assertEquals("blue", facts.current("preference.favorite.color")?.value)
        assertEquals("pizza", facts.current("preference.favorite.food")?.value)
        assertEquals("a Lion", facts.current("preference.favorite.animal")?.value)
        assertEquals(3, facts.latestFacts().size)
    }

    // ---------- 24, 25, 35 ordering ----------

    @Test
    fun historicalImportCannotReplaceNewerPreference() {
        val conversationId = conversation()
        val older = insertRawMessage(conversationId, "user", "My favorite animal is a Lion", 1_000L)
        val newer = insertRawMessage(conversationId, "user", "My favorite animal is a tiger", 5_000L)

        processSave(conversationId, newer, "My favorite animal is a tiger")
        val stale = processSave(conversationId, older, "My favorite animal is a Lion")

        assertEquals("I've saved that as an earlier preference.", stale?.answer)
        assertEquals("a tiger", facts.current("preference.favorite.animal")?.value)
        assertEquals("a Lion", facts.previous("preference.favorite.animal")?.value)
    }

    @Test
    fun equalTimestampsPreserveMessageOrder() {
        val conversationId = conversation()
        val first = insertRawMessage(conversationId, "user", "My favorite animal is a Lion", 2_000L)
        val second = insertRawMessage(conversationId, "user", "My favorite animal is a tiger", 2_000L)

        processSave(conversationId, first, "My favorite animal is a Lion")
        processSave(conversationId, second, "My favorite animal is a tiger")

        assertEquals("a tiger", facts.current("preference.favorite.animal")?.value)
        assertEquals("a Lion", facts.previous("preference.favorite.animal")?.value)
    }

    // ---------- 29, 30 indexing ----------

    @Test
    fun retrievalStaysFastWithTenThousandFactRecords() {
        val conversationId = conversation()
        val seed = user(conversationId, "My favorite animal is a Lion")
        processSave(conversationId, seed, "My favorite animal is a Lion")

        store.transaction {
            val statement = store.writableDatabase.compileStatement(
                "INSERT INTO seed_personal_facts (fact_key,label,fact_value,normalized_value,source_type,created_at,confirmed) VALUES (?,?,?,?,?,?,1)"
            )
            for (index in 1..10_000) {
                statement.clearBindings()
                statement.bindString(1, "synthetic.key.${index % 500}")
                statement.bindString(2, "favorite synthetic ${index % 500}")
                statement.bindString(3, "value $index")
                statement.bindString(4, "value $index")
                statement.bindString(5, "USER_EDIT")
                statement.bindLong(6, index.toLong())
                statement.executeInsert()
            }
        }

        val started = System.nanoTime()
        val fact = facts.current("preference.favorite.animal")
        val elapsedMs = (System.nanoTime() - started) / 1_000_000L

        assertEquals("a Lion", fact?.value)
        println("Indexed personal-fact retrieval with 10,000 extra rows: ${elapsedMs}ms")
        assertTrue("Indexed retrieval should stay well under 250ms, was ${elapsedMs}ms", elapsedMs < 250)
    }

    @Test
    fun retrievalUsesTheLookupIndex() {
        val plan = store.readableDatabase.rawQuery(
            "EXPLAIN QUERY PLAN SELECT id FROM seed_personal_facts WHERE fact_key=? AND confirmed=1 ORDER BY created_at DESC, id DESC LIMIT 1",
            arrayOf("preference.favorite.animal")
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(cursor.getString(cursor.getColumnCount() - 1))
            }
        }

        assertTrue("Query plan was: $plan", plan.any { it.contains("seed_personal_fact_lookup") })
    }

    // ---------- 33, 34 ----------

    @Test
    fun latestFactsShowsOneCurrentValuePerPreference() {
        val conversationId = conversation()
        val first = user(conversationId, "My favorite animal is a Lion")
        processSave(conversationId, first, "My favorite animal is a Lion")
        val second = user(conversationId, "My favorite animal is a tiger")
        processSave(conversationId, second, "My favorite animal is a tiger")

        val latest = facts.latestFacts()

        assertEquals(1, latest.size)
        assertEquals("a tiger", latest.single().value)
        assertEquals("preference.favorite.animal", latest.single().key)
    }

    @Test
    fun forgettingFactInvalidatesCachedPromptContexts() {
        val conversationId = conversation()
        val messageId = user(conversationId, "My favorite animal is a Lion")
        processSave(conversationId, messageId, "My favorite animal is a Lion")

        val question = user(conversationId, "Do you remember my favorite animal?")
        val revision = store.promptContextRevision()
        assertTrue(store.setPromptContext(question, "cached local context", revision))

        facts.forgetFact("preference.favorite.animal")

        val cached = store.readableDatabase.rawQuery(
            "SELECT prompt_context FROM messages WHERE id=?",
            arrayOf(question.toString())
        ).use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else "missing" }
        assertEquals("", cached)
    }

    // ---------- 27 Module 01 non-regression ----------

    @Test
    fun conversationRecallStillWorksWithPersonalFactsPresent() {
        val conversationId = conversation()
        val firstMessage = user(conversationId, "Wha is the capital of France")
        val factId = user(conversationId, "My favorite animal is a Lion")
        processSave(conversationId, factId, "My favorite animal is a Lion")

        val recall = SQLiteConversationRecall(store)
        val current = user(conversationId, "What was my very first message")
        val result = recall.tryAnswer(conversationId, current, "What was my very first message")

        assertEquals(listOf(firstMessage), result?.sourceMessageIds)
        assertTrue(result?.answer.orEmpty().contains("Wha is the capital of France"))
    }

    // ---------- 11 import ----------

    @Test
    fun importFindsOnlySupportedUserStatements() {
        val conversationId = conversation()
        val supported = user(conversationId, "My favorite animal is a Lion")
        user(conversationId, "Turn on flash")
        assistant(conversationId, "My favorite color is red")

        val candidates = importer.scanCandidates()

        assertEquals(1, candidates.size)
        assertEquals(supported, candidates.single().messageId)
        assertEquals("preference.favorite.animal", candidates.single().key)
    }

    @Test
    fun importDoesNotResurrectOrOverwriteNewerValues() {
        val conversationId = conversation()
        // Explicit, distinct timestamps: an owner correction made later must never be replaced
        // by an older statement discovered by a later import.
        val older = insertRawMessage(conversationId, "user", "My favorite animal is a Lion", 1_000L)
        val newer = insertRawMessage(conversationId, "user", "My favorite animal is a tiger", 5_000L)
        processSave(conversationId, newer, "My favorite animal is a tiger")

        val candidates = importer.scanCandidates()
        assertEquals(1, candidates.size)
        assertEquals(older, candidates.single().messageId)
        assertTrue(candidates.none { it.messageId == newer })

        val imported = importer.importSelected(candidates)

        assertEquals(1, imported[FactSaveStatus.HISTORICAL])
        assertEquals("a tiger", facts.current("preference.favorite.animal")?.value)
        assertEquals("a Lion", facts.previous("preference.favorite.animal")?.value)
    }

    // ---------- 26, 38 safety ----------

    @Test
    fun unsupportedAndMalformedInputIsRejected() {
        val conversationId = conversation()
        val long = user(conversationId, "My favorite animal is " + "a".repeat(600))
        assertNull(processSave(conversationId, long, "My favorite animal is " + "a".repeat(600)))

        val ambiguous = user(conversationId, "My favorite animal is maybe a tiger")
        assertNull(processSave(conversationId, ambiguous, "My favorite animal is maybe a tiger"))

        val command = user(conversationId, "My favorite animal is lion; open Chrome")
        assertNull(processSave(conversationId, command, "My favorite animal is lion; open Chrome"))

        assertTrue(facts.latestFacts().isEmpty())
    }

    private fun createVersionTwoDatabase() {
        val path = context.getDatabasePath(DATABASE_NAME)
        path.parentFile?.mkdirs()
        context.deleteDatabase(DATABASE_NAME)
        val db: SQLiteDatabase = SQLiteDatabase.openOrCreateDatabase(path, null)
        db.execSQL("CREATE TABLE conversations (id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT NOT NULL, created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE messages (id INTEGER PRIMARY KEY AUTOINCREMENT, conversation_id INTEGER NOT NULL, role TEXT NOT NULL, content TEXT NOT NULL, created_at INTEGER NOT NULL, feedback INTEGER NOT NULL DEFAULT 0, prompt_context TEXT NOT NULL DEFAULT '', FOREIGN KEY(conversation_id) REFERENCES conversations(id) ON DELETE CASCADE)")
        db.execSQL("CREATE TABLE memories (id INTEGER PRIMARY KEY AUTOINCREMENT, category TEXT NOT NULL, content TEXT NOT NULL, source TEXT NOT NULL, created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL, confirmed INTEGER NOT NULL DEFAULT 0, importance INTEGER NOT NULL DEFAULT 1)")
        db.execSQL("CREATE TABLE documents (id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT NOT NULL, content TEXT NOT NULL, created_at INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE routines (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL UNIQUE COLLATE NOCASE, commands_json TEXT NOT NULL, enabled INTEGER NOT NULL DEFAULT 1, created_at INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE action_history (id INTEGER PRIMARY KEY AUTOINCREMENT, request TEXT NOT NULL, source TEXT NOT NULL, result TEXT NOT NULL, status TEXT NOT NULL, created_at INTEGER NOT NULL)")
        db.insertOrThrow("conversations", null, ContentValues().apply {
            put("title", "kept conversation")
            put("created_at", 1_000L)
            put("updated_at", 1_000L)
        })
        db.insertOrThrow("messages", null, ContentValues().apply {
            put("conversation_id", 1L)
            put("role", "user")
            put("content", "kept message")
            put("created_at", 1_000L)
        })
        db.insertOrThrow("memories", null, ContentValues().apply {
            put("category", "personal")
            put("content", "kept memory")
            put("source", "test")
            put("created_at", 1_000L)
            put("updated_at", 1_000L)
            put("confirmed", 1)
            put("importance", 3)
        })
        db.version = 2
        db.close()
    }

    private companion object {
        const val DATABASE_NAME = "nova-local.db"
    }
}

package com.seedzero.ai.core.memory

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.seedzero.ai.data.AssistantStore
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * On-device SQLite coverage for NOVA 5.0 Module 01 (Deterministic Memory Core).
 *
 * These tests use the real [AssistantStore] schema (nova-local.db, version 2) against real
 * Android SQLite. The reason -> SQL -> answer path is exercised exactly as MainViewModel calls it.
 */
@RunWith(AndroidJUnit4::class)
class SQLiteConversationRecallTest {

    private lateinit var context: Context
    private lateinit var store: AssistantStore
    private lateinit var recall: SQLiteConversationRecall

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(DATABASE_NAME)
        store = AssistantStore(context)
        recall = SQLiteConversationRecall(store)
    }

    @After
    fun tearDown() {
        store.close()
        context.deleteDatabase(DATABASE_NAME)
    }

    private fun conversation(): Long = store.newConversation("recall test")

    private fun user(conversationId: Long, text: String): Long =
        store.addMessage(conversationId, "user", text)

    private fun assistant(conversationId: Long, text: String): Long =
        store.addMessage(conversationId, "assistant", text)

    /** 1. Query ordering must follow message IDs, not insertion timing. */
    @Test
    fun ordersByMessageId() {
        val conversationId = conversation()
        val first = user(conversationId, "the first line")
        assistant(conversationId, "a reply")
        val second = user(conversationId, "the second line")
        val current = user(conversationId, "what was the first thing i said")

        val firstResult = recall.tryAnswer(conversationId, current, "what was the first thing i said")
        assertEquals(listOf(first), firstResult?.sourceMessageIds)

        val previousResult = recall.tryAnswer(conversationId, current, "what did i just say")
        assertEquals(listOf(second), previousResult?.sourceMessageIds)
    }

    /** 2. More than 500 messages in a single conversation must stay ordered and countable. */
    @Test
    fun handlesConversationsWithOverFiveHundredMessages() {
        val conversationId = conversation()
        val ids = store.transaction {
            (1..520).map { index -> user(conversationId, "message number $index") }
        }
        val current = user(conversationId, "what did i just say")

        val previous = recall.tryAnswer(conversationId, current, "what did i just say")
        assertEquals(listOf(ids.last()), previous?.sourceMessageIds)

        val first = recall.tryAnswer(conversationId, current, "what was my very first message")
        assertEquals(listOf(ids.first()), first?.sourceMessageIds)

        val count = recall.tryAnswer(conversationId, current, "how many messages have i sent")
        assertTrue(count?.answer.orEmpty().contains("520 messages"))
    }

    /** 3. The first *question* is returned, not merely the first message. */
    @Test
    fun retrievesActualFirstQuestion() {
        val conversationId = conversation()
        user(conversationId, "Hello NOVA")
        assistant(conversationId, "Hi, how can I help?")
        val question = user(conversationId, "What is the capital of France?")
        user(conversationId, "Thanks")
        assistant(conversationId, "You are welcome.")
        val current = user(conversationId, "what was the first question i asked")

        val result = recall.tryAnswer(conversationId, current, "what was the first question i asked")
        assertEquals(listOf(question), result?.sourceMessageIds)
        assertTrue(result?.answer.orEmpty().contains("What is the capital of France?"))
    }

    /** 4. The message currently being submitted is never part of its own recall window. */
    @Test
    fun excludesCurrentlySubmittedMessage() {
        val conversationId = conversation()
        val previous = user(conversationId, "an earlier statement")
        val current = user(conversationId, "what did i say to you")

        val result = recall.tryAnswer(conversationId, current, "what did i say to you")
        assertEquals(listOf(previous), result?.sourceMessageIds)
        assertFalse(result?.answer.orEmpty().contains("what did i say to you"))
    }

    /** 5. Recall still works after the app/database is closed and reopened. */
    @Test
    fun retrievesAfterDatabaseReopen() {
        val conversationId = conversation()
        val first = user(conversationId, "persisted first line")
        user(conversationId, "a later line")
        store.close()

        store = AssistantStore(context)
        recall = SQLiteConversationRecall(store)

        val current = user(conversationId, "what did i say first")
        val result = recall.tryAnswer(conversationId, current, "what did i say first")
        assertEquals(listOf(first), result?.sourceMessageIds)
        assertTrue(result?.found == true)
    }

    /** 6. A deleted message is not returned any more. */
    @Test
    fun deletedMessagesAreNotReturned() {
        val conversationId = conversation()
        val older = user(conversationId, "older line")
        val newer = user(conversationId, "newer line")
        store.deleteMessage(newer)

        val current = user(conversationId, "what did i just say")
        val result = recall.tryAnswer(conversationId, current, "what did i just say")
        assertEquals(listOf(older), result?.sourceMessageIds)
        assertFalse(result?.answer.orEmpty().contains("newer line"))
    }

    /** 7. A deleted conversation never leaks into another chat. */
    @Test
    fun deletedConversationDoesNotLeakIntoAnotherChat() {
        val kept = conversation()
        val deleted = conversation()
        val keptFirst = user(kept, "alpha line")
        user(deleted, "beta secret line")

        store.deleteConversation(deleted)

        val current = user(kept, "what was my first message")
        val result = recall.tryAnswer(kept, current, "what was my first message")
        assertEquals(listOf(keptFirst), result?.sourceMessageIds)
        assertFalse(result?.answer.orEmpty().contains("beta secret line"))

        val fromDeleted = recall.tryAnswer(deleted, current, "what was my first message")
        assertFalse(fromDeleted?.found ?: true)
        assertFalse(fromDeleted?.answer.orEmpty().contains("beta secret line"))
    }

    /** 8. An empty conversation reports a deterministic miss. */
    @Test
    fun handlesEmptyConversation() {
        val conversationId = conversation()
        val current = user(conversationId, "what was my first message")

        val result = recall.tryAnswer(conversationId, current, "what was my first message")
        assertFalse(result?.found ?: true)
        assertEquals("I couldn't find that in this conversation.", result?.answer)
    }

    /** 9. A recalled device command stays plain text and never becomes an action. */
    @Test
    fun recalledDeviceCommandRemainsTextOnly() {
        val conversationId = conversation()
        val command = user(conversationId, "Turn on flash")
        val current = user(conversationId, "what did i just say")

        val result = recall.tryAnswer(conversationId, current, "what did i just say")
        assertEquals(listOf(command), result?.sourceMessageIds)
        assertTrue(result?.answer.orEmpty().endsWith("Turn on flash"))

        // The recall path is not a command route: the phrase is not a recall intent, and
        // answering it never records or executes a device action.
        assertNull(ConversationRecall.recognize("Turn on flash"))
        assertTrue(store.actionHistory().isEmpty())
    }

    /** 10. Missing or foreign anchor IDs are rejected rather than answered. */
    @Test
    fun rejectsMissingOrMismatchedAnchor() {
        val conversationId = conversation()
        val other = conversation()
        user(conversationId, "real line")
        val foreignAnchor = user(other, "other chat line")

        val mismatched = recall.tryAnswer(conversationId, foreignAnchor, "what was my first message")
        assertFalse(mismatched?.found ?: true)
        assertTrue(mismatched?.answer.orEmpty().contains("couldn't verify"))

        val missing = recall.tryAnswer(conversationId, 999_999L, "what was my first message")
        assertFalse(missing?.found ?: true)
        assertTrue(missing?.answer.orEmpty().contains("couldn't verify"))
    }

    /** 11. One recall produces exactly one assistant message, as MainViewModel persists it. */
    @Test
    fun recallProducesExactlyOneAssistantMessage() {
        val conversationId = conversation()
        user(conversationId, "hello there")
        val current = user(conversationId, "what did i just say")
        val before = store.messages(conversationId).size

        val result = recall.tryAnswer(conversationId, current, "what did i just say")
        store.addMessage(conversationId, "assistant", result!!.answer)

        assertEquals(1, store.messages(conversationId).count { it.role == "assistant" })
        assertEquals(before + 1, store.messages(conversationId).size)

        // Re-running recall alone must not append a second assistant row.
        recall.tryAnswer(conversationId, current, "what did i just say")
        assertEquals(1, store.messages(conversationId).count { it.role == "assistant" })
    }

    /** 12. Recall works with no GGUF model present at all. */
    @Test
    fun recallWorksWithNoGgufModelLoaded() {
        val models = context.filesDir.listFiles()?.filter { it.name.endsWith(".gguf") } ?: emptyList()
        assertTrue("This test expects no GGUF model to be loaded.", models.isEmpty())

        val conversationId = conversation()
        user(conversationId, "offline line")
        val current = user(conversationId, "what did i just say")

        val result = recall.tryAnswer(conversationId, current, "what did i just say")
        assertTrue(result?.found ?: false)
    }

    /** MainViewModel-facing wrapper: non-recall text must fall through to the normal route. */
    @Test
    fun memoryCoreFallsThroughForOrdinaryMessages() = runBlocking {
        val core = MemoryCore(store)
        val conversationId = conversation()
        val current = user(conversationId, "Explain how neural networks learn")
        assertNull(core.process(conversationId, current, "Explain how neural networks learn"))
    }

    /** MainViewModel-facing wrapper: recall text returns a deterministic answer. */
    @Test
    fun memoryCoreAnswersRecallText() = runBlocking {
        val core = MemoryCore(store)
        val conversationId = conversation()
        user(conversationId, "remembered line")
        val current = user(conversationId, "what did i just say")

        val result = core.process(conversationId, current, "what did i just say")
        assertEquals("LOCAL_CONVERSATION_RECALL", result?.method)
        assertTrue(result?.answer.orEmpty().contains("remembered line"))
    }

    private companion object {
        // Mirrors AssistantStore.DATABASE_NAME, which is private to the store.
        const val DATABASE_NAME = "nova-local.db"
    }
}

package com.seedzero.ai.core.memory

import java.util.Locale

enum class RecallIntent {
    FIRST_USER_MESSAGE,
    PREVIOUS_USER_MESSAGE,
    FIRST_USER_QUESTION,
    FIRST_ASSISTANT_MESSAGE,
    PREVIOUS_ASSISTANT_MESSAGE,
    USER_MESSAGE_COUNT,
    PREVIOUS_TOPIC,
    RECENT_COUNTRY
}

data class RecallEntry(
    val id: Long,
    val conversationId: Long,
    val role: String,
    val content: String
)

data class RecallResult(
    val answer: String,
    val sourceMessageIds: List<Long> = emptyList(),
    val found: Boolean,
    val method: String = "LOCAL_CONVERSATION_RECALL"
)

object ConversationRecall {

    private val replacements = mapOf(
        "wat" to "what",
        "wha" to "what",
        "wats" to "what is",
        "whats" to "what is",
        "u" to "you",
        "ur" to "your",
        "pls" to "please",
        "plz" to "please",
        "msg" to "message",
        "msgs" to "messages",
        "nd" to "and",
        "abt" to "about",
        "qstn" to "question"
    )

    private val questionStart = Regex(
        "^(what|who|when|where|why|how|which|" +
        "can|could|would|will|is|are|was|were|" +
        "do|does|did|have|has|should|may)\\b"
    )

    private val countryPatterns = listOf(
        Regex(
            "(?i)\\bcapital (?:city )?of " +
            "([\\p{L}][\\p{L}'-]*" +
            "(?:\\s+[\\p{L}][\\p{L}'-]*){0,3})" +
            "\\s*[?.!]*$"
        )
    )

    private fun normalize(input: String): String {
        return input
            .lowercase(Locale.ROOT)
            .replace("what's", "what is")
            .replace("what’s", "what is")
            .replace(Regex("[^\\p{L}\\p{N}\\s]"), " ")
            .trim()
            .split(Regex("\\s+"))
            .filter { it.isNotBlank() }
            .joinToString(" ") { replacements[it] ?: it }
            .removePrefix("please ")
            .removeSuffix(" please")
            .trim()
    }

    fun recognize(input: String): RecallIntent? {
        val text = normalize(input)

        return when (text) {

            "what was my first message",
            "what is my first message",
            "what did i say first",
            "repeat my first message",
            "show my first message",
            "what was the first thing i said",
            "what was the first thing i told you",
            "what was the first message i sent",
            "what was my very first message" ->
                RecallIntent.FIRST_USER_MESSAGE

            "what was my first question",
            "what was the first question i asked",
            "what was the first question i asked you",
            "what was the very first question i asked you",
            "what was the very first question i asked you repeat it exactly",
            "repeat my first question",
            "repeat my first question exactly",
            "what did i ask you first" ->
                RecallIntent.FIRST_USER_QUESTION

            "what did i say",
            "what did i say to you",
            "what did i just say",
            "what did i tell you",
            "what did i just tell you",
            "what was my previous message",
            "what was my last message",
            "repeat my last message",
            "repeat my previous message",
            "show my previous message",
            "what did i say before this",
            "repeat what i just said" ->
                RecallIntent.PREVIOUS_USER_MESSAGE

            "what was your first response",
            "what was your first reply",
            "what did you say first",
            "repeat your first response" ->
                RecallIntent.FIRST_ASSISTANT_MESSAGE

            "what did you say",
            "what did you just say",
            "repeat your last response",
            "repeat your last reply",
            "what was your previous response",
            "what was your last response",
            "what was your last reply" ->
                RecallIntent.PREVIOUS_ASSISTANT_MESSAGE

            "how many messages have i sent",
            "how many messages did i send",
            "count my messages",
            "how many times have i messaged you" ->
                RecallIntent.USER_MESSAGE_COUNT

            "what were we talking about",
            "what were we just talking about",
            "what were we discussing",
            "what were we just discussing",
            "what was our previous topic" ->
                RecallIntent.PREVIOUS_TOPIC

            "what country were we talking about",
            "what country were we just talking about",
            "which country were we talking about",
            "which country were we just talking about" ->
                RecallIntent.RECENT_COUNTRY

            else -> null
        }
    }

    fun isQuestion(content: String): Boolean {
        val clean = content.trim()
        if (clean.isBlank()) return false

        return clean.endsWith("?") ||
            questionStart.containsMatchIn(normalize(clean))
    }

    fun extractCountryReference(
        content: String
    ): String? {
        val clean = content.trim()

        for (pattern in countryPatterns) {
            val candidate = pattern.find(clean)
                ?.groupValues
                ?.getOrNull(1)
                ?.trim()
                ?: continue

            val words = candidate
                .lowercase(Locale.ROOT)
                .split(Regex("\\s+"))

            val invalidWords = setOf(
                "what", "why", "how", "when",
                "where", "is", "was", "were",
                "and", "or", "please", "now",
                "today", "you", "tell", "me",
                "country", "city", "it",
                "again", "exactly"
            )

            if (words.any { it in invalidWords }) {
                continue
            }

            return candidate
        }

        return null
    }

    fun answer(
        intent: RecallIntent,
        conversationId: Long,
        currentMessageId: Long,
        entries: Sequence<RecallEntry>
    ): RecallResult {

        val prior = entries.filter {
            it.conversationId == conversationId &&
            it.id < currentMessageId &&
            it.content.isNotBlank()
        }

        fun missing(): RecallResult {
            return RecallResult(
                answer = "I couldn't find that in this conversation.",
                found = false
            )
        }

        fun quote(
            entry: RecallEntry?,
            introduction: String
        ): RecallResult {
            if (entry == null) return missing()

            return RecallResult(
                answer = "$introduction\n${entry.content}",
                sourceMessageIds = listOf(entry.id),
                found = true
            )
        }

        // Repository supplies entries oldest-first.
        // The sequence may be consumed only once.

        return when (intent) {

            RecallIntent.FIRST_USER_MESSAGE -> {
                quote(
                    prior.firstOrNull { it.role == "user" },
                    "Your first message was:"
                )
            }

            RecallIntent.PREVIOUS_USER_MESSAGE -> {
                quote(
                    prior.lastOrNull { it.role == "user" },
                    "Your previous message was:"
                )
            }

            RecallIntent.FIRST_USER_QUESTION -> {
                quote(
                    prior.firstOrNull {
                        it.role == "user" &&
                        isQuestion(it.content)
                    },
                    "The first question I found was:"
                )
            }

            RecallIntent.FIRST_ASSISTANT_MESSAGE -> {
                quote(
                    prior.firstOrNull { it.role == "assistant" },
                    "My first response was:"
                )
            }

            RecallIntent.PREVIOUS_ASSISTANT_MESSAGE -> {
                quote(
                    prior.lastOrNull { it.role == "assistant" },
                    "My previous response was:"
                )
            }

            RecallIntent.USER_MESSAGE_COUNT -> {
                val count = prior.count { it.role == "user" }
                RecallResult(
                    answer = "You sent $count messages before this one.",
                    found = true
                )
            }

            RecallIntent.PREVIOUS_TOPIC -> {
                val message = prior.lastOrNull {
                    it.role == "user" &&
                    recognize(it.content) == null
                }

                quote(
                    message,
                    "Your last non-recall message was:"
                )
            }

            RecallIntent.RECENT_COUNTRY -> {
                val message = prior.lastOrNull {
                    it.role == "user" &&
                    recognize(it.content) == null
                }

                val country = message?.let {
                    extractCountryReference(it.content)
                }

                if (country == null || message == null) {
                    missing()
                } else {
                    RecallResult(
                        answer = "You asked about the capital of $country.",
                        sourceMessageIds = listOf(message.id),
                        found = true
                    )
                }
            }
        }
    }
}

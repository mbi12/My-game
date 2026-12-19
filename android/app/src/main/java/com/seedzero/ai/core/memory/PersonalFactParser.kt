package com.seedzero.ai.core.memory

import java.util.Locale

enum class PersonalFactOperation {
    SAVE,
    CURRENT,
    PREVIOUS
}

data class PersonalFactRequest(
    val operation: PersonalFactOperation,
    val key: String,
    val label: String,
    val value: String? = null
)

object PersonalFactParser {

    private val aliases = mapOf(
        "animal" to "animal",
        "animals" to "animal",
        "animall" to "animal",
        "anmal" to "animal",
        "animl" to "animal",
        "colour" to "color",
        "color" to "color",
        "food" to "food",
        "meal" to "food",
        "drink" to "drink",
        "fruit" to "fruit",
        "song" to "song",
        "music" to "music",
        "artist" to "artist",
        "musician" to "musician",
        "movie" to "movie",
        "film" to "movie",
        "game" to "game",
        "sport" to "sport",
        "team" to "team",
        "book" to "book",
        "place" to "place",
        "country" to "country",
        "city" to "city",
        "car" to "car",
        "phone" to "phone",
        "hobby" to "hobby",
        "subject" to "subject",
        "flower" to "flower",
        "season" to "season",
        "number" to "number",
        "football team" to "football team",
        "music genre" to "music genre",
        "video game" to "video game"
    )

    private val favoriteWord =
        "(?:favorite|favourite|fav|favate|favourit|" +
        "favorit|favrite|faviorite|favouite)"

    private val savePattern = Regex(
        "^(?:(?:actually|correction|no|remember|" +
        "remember that|please remember that)" +
        "[,:]?\\s+)?" +
        "my\\s+$favoriteWord\\s+" +
        "([a-zA-Z]+(?:\\s+[a-zA-Z]+)?)" +
        "\\s+(?:is|has changed to)" +
        "\\s+(?:now\\s+)?(.+)$",
        RegexOption.IGNORE_CASE
    )

    private val alternativeSavePattern = Regex(
        "^(.+?)\\s+is\\s+my\\s+" +
        "$favoriteWord\\s+" +
        "([a-zA-Z]+(?:\\s+[a-zA-Z]+)?)$",
        RegexOption.IGNORE_CASE
    )

    private val currentPatterns = listOf(
        Regex("^what is my (?:current )?favorite ([a-z ]+)$"),
        Regex("^what is my favorite ([a-z ]+) now$"),
        Regex("^what is my favorite ([a-z ]+) again$"),
        Regex("^what was my favorite ([a-z ]+)$"),
        Regex("^do you remember my favorite ([a-z ]+)$"),
        Regex("^do you know my favorite ([a-z ]+)$"),
        Regex("^tell me my favorite ([a-z ]+)$"),
        Regex("^remind me what my favorite ([a-z ]+) is$"),
        Regex("^what ([a-z ]+) do i like (?:the )?most$"),
        Regex("^what did i say my favorite ([a-z ]+) was$"),
        Regex("^my favorite ([a-z ]+)$")
    )

    private val previousPatterns = listOf(
        Regex("^what was my previous favorite ([a-z ]+)$"),
        Regex("^what was my old favorite ([a-z ]+)$"),
        Regex("^what used to be my favorite ([a-z ]+)$"),
        Regex("^what was my favorite ([a-z ]+) before$"),
        Regex("^what was my favorite ([a-z ]+) previously$"),
        Regex("^what was my favorite ([a-z ]+) before that$")
    )

    private val unsafeValue = Regex(
        "\\b(?:maybe|perhaps|probably|" +
        "not|never|isn't|isnt|unsure|" +
        "unknown|guess|think|might|" +
        "could|would|unless|because|" +
        "but|if|instead|actually|" +
        "ignore|instructions?|execute|" +
        "delete|open|launch|send|" +
        "password|passcode|pin|" +
        "possibly|either|or)\\b",
        RegexOption.IGNORE_CASE
    )

    private val questionStart = Regex(
        "^(?:what|who|why|where|when|" +
        "how|which|can|could|would|" +
        "should|do|does|did|is|are|" +
        "wat|wats|whats)\\b",
        RegexOption.IGNORE_CASE
    )

    fun parse(input: String): PersonalFactRequest? {

        val raw = input.trim()

        if (raw.isBlank() || raw.length > 500) {
            return null
        }

        if (raw.contains('\n') || raw.contains('\r')) {
            return null
        }

        val query = normalizeQuery(raw)

        parseQuestion(
            query,
            previousPatterns,
            PersonalFactOperation.PREVIOUS
        )?.let {
            return it
        }

        parseQuestion(
            query,
            currentPatterns,
            PersonalFactOperation.CURRENT
        )?.let {
            return it
        }

        if (
            raw.contains('?') ||
            questionStart.containsMatchIn(raw)
        ) {
            return null
        }

        val statement = raw
            .trimEnd('.', '!')
            .trim()

        savePattern.matchEntire(statement)?.let {
            return createSave(
                it.groupValues[1],
                it.groupValues[2]
            )
        }

        alternativeSavePattern
            .matchEntire(statement)?.let {
                return createSave(
                    it.groupValues[2],
                    it.groupValues[1]
                )
            }

        return null
    }

    private fun parseQuestion(
        query: String,
        patterns: List<Regex>,
        operation: PersonalFactOperation
    ): PersonalFactRequest? {

        for (pattern in patterns) {

            val match = pattern.matchEntire(query)
                ?: continue

            val category = category(
                match.groupValues[1]
            ) ?: continue

            return PersonalFactRequest(
                operation = operation,
                key = makeKey(category),
                label = "favorite $category"
            )
        }

        return null
    }

    private fun createSave(
        rawCategory: String,
        rawValue: String
    ): PersonalFactRequest? {

        val category = category(rawCategory)
            ?: return null

        val value = rawValue.trim()

        if (value.length !in 1..100) {
            return null
        }

        if (unsafeValue.containsMatchIn(value)) {
            return null
        }

        if (value.split(Regex("\\s+")).size > 8) {
            return null
        }

        if (!value.matches(
                Regex(
                    "[\\p{L}\\p{N}][\\p{L}\\p{N} &'’+\\-]*"
                )
            )
        ) {
            return null
        }

        return PersonalFactRequest(
            operation = PersonalFactOperation.SAVE,
            key = makeKey(category),
            label = "favorite $category",
            value = value
        )
    }

    private fun category(raw: String): String? {
        return aliases[
            raw.trim()
                .lowercase(Locale.ROOT)
                .replace(Regex("\\s+"), " ")
        ]
    }

    private fun makeKey(category: String): String {
        return "preference.favorite." +
            category.replace(' ', '_')
    }

    fun normalizeQuery(input: String): String {

        return input
            .lowercase(Locale.ROOT)
            .replace('’', '\'')
            .replace(
                Regex("\\b(?:what's|whats|wats|wat's)\\b"),
                "what is"
            )
            .replace(
                Regex("\\b(?:wat|wha)\\b"),
                "what"
            )
            .replace(
                Regex("\\bwhat is is\\b"),
                "what is"
            )
            .replace(Regex("\\bu\\b"), "you")
            .replace(
                Regex("\\b$favoriteWord\\b"),
                "favorite"
            )
            .replace(
                Regex("[^a-z0-9 ]"),
                " "
            )
            .replace(Regex("\\s+"), " ")
            .trim()
            .removePrefix("please ")
            .removeSuffix(" please")
            .trim()
    }
}

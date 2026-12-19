package com.seedzero.ai.commands

import java.text.Normalizer
import java.util.Locale

/** Small deterministic normalization for the offline router; this is not a language model. */
object TextNormalizer {
    fun normalize(input: String): String {
        var text = Normalizer.normalize(input, Normalizer.Form.NFKC).lowercase(Locale.ROOT)
            .replace('\u2019', '\'').replace('\u2018', '\'')
        val contractions = linkedMapOf(
            "what's" to "what is", "who's" to "who is", "where's" to "where is",
            "how's" to "how is", "i'm" to "i am", "you're" to "you are",
            "don't" to "do not", "doesn't" to "does not", "didn't" to "did not",
            "can't" to "can not", "cannot" to "can not", "won't" to "will not",
            "isn't" to "is not", "aren't" to "are not", "wouldn't" to "would not",
            "couldn't" to "could not", "shouldn't" to "should not"
        )
        contractions.forEach { (from, to) ->
            text = text.replace(Regex("(?<![\\p{L}\\p{N}])${Regex.escape(from)}(?![\\p{L}\\p{N}])"), to)
        }
        val corrections = linkedMapOf(
            "wats" to "what is", "whats" to "what is", "wat" to "what",
            "dont" to "do not", "cant" to "can not", "wont" to "will not",
            "pls" to "please", "plz" to "please", "u" to "you", "ur" to "your",
            "nd" to "and", "wanna" to "want to"
        )
        corrections.forEach { (from, to) ->
            text = text.replace(Regex("(?<![\\p{L}\\p{N}])${Regex.escape(from)}(?![\\p{L}\\p{N}])"), to)
        }
        return text
            .replace(Regex("[^\\p{L}\\p{N}%:]+"), " ")
            .trim()
            .replace(Regex("\\s+"), " ")
    }

    /** Removes only conventional politeness/wake words, never negation or hypothetical wording. */
    fun commandForm(input: String): String {
        var text = normalize(input)
        val prefixes = listOf(
            "hey nova ", "hello nova ", "nova ", "please ",
            "can you ", "could you ", "would you ", "will you "
        )
        var changed: Boolean
        do {
            changed = false
            for (prefix in prefixes) {
                if (text.startsWith(prefix)) {
                    text = text.removePrefix(prefix).trim()
                    changed = true
                    break
                }
            }
        } while (changed)

        val suffixes = listOf(" for me", " please", " thanks", " thank you")
        do {
            changed = false
            for (suffix in suffixes) {
                if (text.endsWith(suffix)) {
                    text = text.removeSuffix(suffix).trim()
                    changed = true
                    break
                }
            }
        } while (changed)
        return text
    }

    fun isAffirmative(input: String): Boolean = !hasQuotedSpan(input) && normalize(input) in setOf(
        "yes", "yeah", "yep", "yup", "sure", "okay", "ok", "go ahead", "do it",
        "confirm", "confirm it", "yes please", "okay please"
    )

    fun isNegative(input: String): Boolean = !hasQuotedSpan(input) && normalize(input) in setOf(
        "no", "nope", "nah", "cancel", "cancel it", "stop", "stop that", "do not", "no thanks"
    )

    fun isEmergencyStop(input: String): Boolean = !hasQuotedSpan(input) && normalize(input) in setOf(
        "stop", "stop generation", "stop response", "cancel", "cancel generation",
        "cancel response", "abort", "emergency stop", "stop now", "that is enough"
    )

    private fun hasQuotedSpan(input: String): Boolean =
        Regex("""["'“‘][^"'“”‘’]{1,500}["'”’]""", RegexOption.DOT_MATCHES_ALL).containsMatchIn(input)

    fun isHypotheticalOrNegative(input: String): Boolean {
        if (hasQuotedSpan(input)) return true
        // URL path/query text is user-supplied navigation data, not command negation.
        val text = normalize(input.replace(Regex("(?i)https?://\\S+"), " url "))
        return Regex("\\b(?:no|not|never|without|avoid|if|suppose|hypothetically|imagine|maybe|perhaps|what happens if|what if|can i|could i|should i|would it|is it safe|is it possible)\\b")
            .containsMatchIn(text)
    }
}

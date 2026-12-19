package com.seedzero.ai.commands

import java.math.BigDecimal
import java.math.MathContext
import java.text.Normalizer
import java.util.Locale

sealed interface MathResult {
    data class Value(val text: String) : MathResult
    data class Clarification(val text: String) : MathResult
    data class Error(val text: String) : MathResult
}

/** Bounded recursive-descent calculator. It never evaluates Kotlin, JavaScript, or shell code. */
object MathEngine {
    private const val MAX_INPUT_CHARS = 8_192
    private const val MAX_EXPRESSION_CHARS = 512
    private const val MAX_EXPRESSION_TOKENS = 128
    private const val MAX_PARENTHESIS_DEPTH = 64
    private val context = MathContext.DECIMAL64
    private val numberWords = mapOf(
        "zero" to "0", "oh" to "0", "one" to "1", "two" to "2", "three" to "3",
        "four" to "4", "five" to "5", "six" to "6", "seven" to "7", "eight" to "8",
        "nine" to "9", "ten" to "10", "eleven" to "11", "twelve" to "12", "thirteen" to "13",
        "fourteen" to "14", "fifteen" to "15", "sixteen" to "16", "seventeen" to "17",
        "eighteen" to "18", "nineteen" to "19", "twenty" to "20"
    )

    fun calculate(input: String): MathResult? {
        if (input.length > MAX_INPUT_CHARS) {
            return MathResult.Clarification("That calculation or conversion is too long to process safely. Keep it under $MAX_INPUT_CHARS characters.")
        }
        if (TextNormalizer.isHypotheticalOrNegative(input)) return null
        val normalized = normalizeMathText(input)
        val lowerOriginal = Normalizer.normalize(input, Normalizer.Form.NFKC).lowercase(Locale.ROOT)
        if (normalized.length > MAX_INPUT_CHARS) {
            return MathResult.Clarification("That calculation or conversion is too long to process safely. Keep it under $MAX_INPUT_CHARS characters.")
        }
        if (isUnitConversionRequest(normalized)) return convertUnits(normalized)
        if (!looksMathematical(normalized, lowerOriginal)) return null

        val expression = normalizeExpression(normalized) ?: return null
        if (expression.length > MAX_EXPRESSION_CHARS) {
            return MathResult.Clarification("That calculation is too long to process safely. Keep it under $MAX_EXPRESSION_CHARS characters.")
        }
        if (maximumParenthesisDepth(expression) > MAX_PARENTHESIS_DEPTH) {
            return MathResult.Clarification("That calculation has too many nested parentheses. Keep nesting at or below $MAX_PARENTHESIS_DEPTH levels.")
        }
        val tokens = tokenize(expression)
        if (tokens.size > MAX_EXPRESSION_TOKENS) {
            return MathResult.Clarification("That calculation has too many parts to process safely. Please simplify it.")
        }
        val unknown = tokens.filterIsInstance<Token.Unknown>().map { it.value }.distinct()
        if (unknown.isNotEmpty()) {
            val variable = unknown.firstOrNull { it.length == 1 && it[0].isLetter() }
            return if (variable != null) MathResult.Clarification(
                "Did you mean “$variable” as a variable, or was it a typing mistake? I haven't calculated the expression."
            ) else MathResult.Clarification("I couldn't identify “${unknown.first()}” as a number or operation. Please rephrase the calculation.")
        }
        return try {
            val parser = Parser(tokens)
            val value = parser.parse()
            MathResult.Value(format(value))
        } catch (_: DivisionByZero) {
            MathResult.Error("Division by zero is undefined.")
        } catch (_: ParseFailure) {
            MathResult.Clarification("I couldn't parse that calculation unambiguously. Please add numbers or parentheses.")
        } catch (_: ArithmeticException) {
            MathResult.Error("That calculation is outside the supported decimal range.")
        }
    }

    fun answer(input: String): String? = when (val result = calculate(input)) {
        is MathResult.Value -> result.text
        is MathResult.Clarification -> result.text
        is MathResult.Error -> result.text
        null -> null
    }

    private fun normalizeMathText(input: String): String {
        var protected = Normalizer.normalize(input, Normalizer.Form.NFKC)
            .replace(Regex("\\.(?=\\d)"), " decimalpoint ")
            .replace("(", " leftparen ").replace(")", " rightparen ")
            .replace("+", " plus ").replace("−", " minus ").replace("-", " minus ")
            .replace("×", " times ").replace("÷", " divided by ")
            .replace("*", " times ").replace("/", " divided by ")
        return TextNormalizer.normalize(protected)
            .replace("decimalpoint", ".")
            .replace(Regex("(?<=\\d)\\s*\\.\\s*(?=\\d)"), ".")
            .replace("leftparen", "(")
            .replace("rightparen", ")")
    }

    private fun looksMathematical(normalized: String, raw: String): Boolean {
        val hasNumber = Regex("\\d").containsMatchIn(normalized) || numberWords.keys.any { word ->
            Regex("\\b${Regex.escape(word)}\\b").containsMatchIn(normalized)
        }
        val operatorWord = Regex("\\b(?:plus|add|added|minus|subtract|less|times|multiply|multiplied|divide|divided|over|percent|percentage|calculate|compute|solve|what is|how much)\\b|%").containsMatchIn(normalized)
        val symbol = Regex("[+*/×÷()%]|\\bminus\\b").containsMatchIn(raw)
        return hasNumber && (operatorWord || symbol || normalized.matches(Regex(".*\\d\\s*[-+*/].*")))
    }

    private fun normalizeExpression(input: String): String? {
        var text = input.trim()
        val prefixes = listOf("what is ", "how much is ", "calculate ", "compute ", "solve ", "please calculate ")
        var changed: Boolean
        do {
            changed = false
            prefixes.forEach { prefix ->
                if (text.startsWith(prefix)) { text = text.removePrefix(prefix).trim(); changed = true; return@forEach }
            }
        } while (changed && prefixes.any { text.startsWith(it) })
        text = text.replace(Regex("(?i)(\\d+(?:\\.\\d+)?)\\s*(?:percent|percentage|%)\\s+of\\s+(.+)$"), "((\$1/100)*(\$2))")
            .replace(Regex("(?i)\\bpercent(?:age)?\\s+of\\b"), "/100 *")
        numberWords.forEach { (word, digit) -> text = text.replace(Regex("\\b${Regex.escape(word)}\\b"), digit) }
        val replacements = listOf(
            Regex("\\bmultiplied\\s+by\\b|\\bmultiply\\s+by\\b|\\btimes\\b|\\bmultiplied\\b") to " * ",
            Regex("\\bdivided\\s+by\\b|\\bdivide\\s+by\\b|\\bdivided\\b|\\bdivide\\b|\\bover\\b") to " / ",
            Regex("\\bplus\\b|\\badded\\s+to\\b|\\badd\\b") to " + ",
            Regex("\\bminus\\b|\\bsubtract\\b|\\bless\\b") to " - ",
            Regex("\\bx\\b|×") to " * ",
            Regex("÷") to " / "
        )
        replacements.forEach { (pattern, replacement) -> text = text.replace(pattern, replacement) }
        text = text.replace(Regex("[^\\p{L}\\p{N}.()+*/%\\- ]"), " ")
            .replace(Regex("\\s+"), " ").trim()
        return text.takeIf { it.isNotBlank() }
    }

    private fun maximumParenthesisDepth(expression: String): Int {
        var depth = 0
        var maximum = 0
        expression.forEach { character ->
            when (character) {
                '(' -> {
                    depth++
                    maximum = maxOf(maximum, depth)
                }
                ')' -> depth = (depth - 1).coerceAtLeast(0)
            }
        }
        return maximum
    }

    private fun isUnitConversionRequest(text: String): Boolean =
        Regex("\\b(?:convert|how many|what is)\\b.*\\b(?:to|in)\\b").containsMatchIn(text) &&
            Regex("\\d").containsMatchIn(text)

    private fun convertUnits(text: String): MathResult? {
        val match = Regex("(?i)^(?:please\\s+)?(?:convert\\s+)?(-?\\d+(?:\\.\\d+)?)\\s*([a-z°]+)\\s+(?:to|in)\\s+([a-z°]+)$")
            .matchEntire(text.trim()) ?: return MathResult.Clarification("Please specify a value and units, for example “convert 5 km to miles”.")
        val value = match.groupValues[1].toBigDecimalOrNull() ?: return MathResult.Error("That value is not a valid decimal number.")
        val from = normalizeUnit(match.groupValues[2])
        val to = normalizeUnit(match.groupValues[3])
        val converted = when (from to to) {
            "km" to "mi" -> value.multiply("0.6213711922".toBigDecimal(), context)
            "mi" to "km" -> value.multiply("1.609344".toBigDecimal(), context)
            "m" to "ft" -> value.multiply("3.280839895".toBigDecimal(), context)
            "ft" to "m" -> value.multiply("0.3048".toBigDecimal(), context)
            "cm" to "in" -> value.divide("2.54".toBigDecimal(), context)
            "in" to "cm" -> value.multiply("2.54".toBigDecimal(), context)
            "kg" to "lb" -> value.multiply("2.204622622".toBigDecimal(), context)
            "lb" to "kg" -> value.divide("2.204622622".toBigDecimal(), context)
            "c" to "f" -> value.multiply("1.8".toBigDecimal(), context).add("32".toBigDecimal(), context)
            "f" to "c" -> value.subtract("32".toBigDecimal(), context).divide("1.8".toBigDecimal(), context)
            else -> return MathResult.Clarification("I don't support converting ${match.groupValues[2]} to ${match.groupValues[3]}. Supported pairs include km/miles, meters/feet, cm/inches, kg/pounds and Celsius/Fahrenheit.")
        }
        return MathResult.Value("${format(converted)} ${match.groupValues[3]}")
    }

    private fun normalizeUnit(value: String): String = when (value.lowercase(Locale.ROOT)) {
        "km", "kilometer", "kilometre", "kilometers", "kilometres" -> "km"
        "mi", "mile", "miles" -> "mi"
        "m", "meter", "metre", "meters", "metres" -> "m"
        "ft", "foot", "feet" -> "ft"
        "cm", "centimeter", "centimetre", "centimeters", "centimetres" -> "cm"
        "in", "inch", "inches" -> "in"
        "kg", "kilogram", "kilograms" -> "kg"
        "lb", "lbs", "pound", "pounds" -> "lb"
        "c", "°c", "celsius" -> "c"
        "f", "°f", "fahrenheit" -> "f"
        else -> value.lowercase(Locale.ROOT)
    }

    private fun format(value: BigDecimal): String {
        val clean = value.round(context).stripTrailingZeros()
        if (clean.compareTo(BigDecimal.ZERO) == 0) return "0"
        return clean.toPlainString()
    }

    private sealed interface Token {
        data class Number(val value: BigDecimal) : Token
        data class Operator(val value: Char) : Token
        data object Left : Token
        data object Right : Token
        data class Unknown(val value: String) : Token
    }

    private fun tokenize(input: String): List<Token> {
        val result = ArrayList<Token>()
        val tokenPattern = Regex("\\d+(?:\\.\\d+)?|\\.\\d+|[()+*/-]|[\\p{L}]+|%")
        var consumed = 0
        for (match in tokenPattern.findAll(input)) {
            if (input.substring(consumed, match.range.first).isNotBlank()) result += Token.Unknown(input.substring(consumed, match.range.first).trim())
            consumed = match.range.last + 1
            val token = match.value
            result += when (token) {
                "+", "-", "*", "/" -> Token.Operator(token.single())
                "(" -> Token.Left
                ")" -> Token.Right
                "%" -> Token.Unknown("%")
                else -> token.toBigDecimalOrNull()?.let(Token::Number) ?: Token.Unknown(token)
            }
        }
        if (input.substring(consumed).isNotBlank()) result += Token.Unknown(input.substring(consumed).trim())
        return result
    }

    private class Parser(private val tokens: List<Token>) {
        private var index = 0
        fun parse(): BigDecimal {
            if (tokens.isEmpty()) throw ParseFailure
            val result = expression()
            if (index != tokens.size) throw ParseFailure
            return result
        }
        private fun expression(): BigDecimal {
            var value = term()
            while (true) {
                val op = (tokens.getOrNull(index) as? Token.Operator)?.value ?: return value
                if (op != '+' && op != '-') return value
                index++
                val right = term()
                value = if (op == '+') value.add(right, context) else value.subtract(right, context)
            }
        }
        private fun term(): BigDecimal {
            var value = unary()
            while (true) {
                val op = (tokens.getOrNull(index) as? Token.Operator)?.value ?: return value
                if (op != '*' && op != '/') return value
                index++
                val right = unary()
                value = when (op) {
                    '*' -> value.multiply(right, context)
                    '/' -> {
                        if (right.compareTo(BigDecimal.ZERO) == 0) throw DivisionByZero
                        value.divide(right, context)
                    }
                    else -> throw ParseFailure
                }
            }
        }
        private fun unary(): BigDecimal {
            val op = (tokens.getOrNull(index) as? Token.Operator)?.value
            if (op == '+' || op == '-') {
                index++
                val value = unary()
                return if (op == '-') value.negate(context) else value
            }
            return primary()
        }
        private fun primary(): BigDecimal = when (val token = tokens.getOrNull(index++)) {
            is Token.Number -> token.value
            Token.Left -> expression().also { if (tokens.getOrNull(index++) != Token.Right) throw ParseFailure }
            else -> { index--; throw ParseFailure }
        }
    }

    private data object ParseFailure : RuntimeException()
    private data object DivisionByZero : RuntimeException()
}

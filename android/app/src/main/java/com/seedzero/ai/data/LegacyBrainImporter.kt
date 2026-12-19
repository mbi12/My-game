package com.seedzero.ai.data

import org.json.JSONObject

 data class LegacyExample(val input: String, val response: String, val rejected: Boolean)
data class LegacyFact(val subject: String, val relation: String, val value: String)
data class LegacyDocument(val title: String, val text: String)
data class LegacyImportPlan(
    val sourceVersion: Int,
    val assistantName: String?,
    val examples: List<LegacyExample>,
    val facts: List<LegacyFact>,
    val documents: List<LegacyDocument>
) {
    val positiveExamples get() = examples.count { !it.rejected }
    val rejectedExamples get() = examples.count { it.rejected }
}

/** Safely imports facts/examples from old Seed Zero JSON; neural weights are intentionally ignored. */
object LegacyBrainImporter {
    private const val MAX_EXAMPLES = 20_000
    private const val MAX_FACTS = 10_000
    private const val MAX_DOCUMENTS = 100
    private const val MAX_TOTAL_TEXT = 2_000_000

    fun parse(jsonText: String): LegacyImportPlan {
        require(jsonText.length <= 20 * 1024 * 1024) { "Choose a legacy brain backup smaller than 20 MB." }
        val root = JSONObject(jsonText)
        val version = root.optInt("version", -1)
        require(version in 1..2) { "This is not a supported Seed Zero version 1 or 2 backup." }

        val outputs = root.optJSONArray("outputs")
        val memory = root.optJSONArray("memory")
        val examples = ArrayList<LegacyExample>()
        var totalText = 0
        if (memory != null) {
            require(memory.length() <= MAX_EXAMPLES) { "This backup contains too many learned examples." }
            for (i in 0 until memory.length()) {
                val item = memory.optJSONObject(i) ?: continue
                val input = item.optString("input", "").trim().take(500)
                val outputIndex = item.optInt("output", -1)
                if (input.isBlank() || outputIndex < 0 || outputs == null || outputIndex >= outputs.length()) continue
                val rawOutput = outputs.opt(outputIndex)
                val response = if (rawOutput is JSONObject) rawOutput.optString("text", "") else rawOutput?.toString().orEmpty()
                val cleanResponse = response.trim().take(1_000)
                if (cleanResponse.isBlank()) continue
                totalText += input.length + cleanResponse.length
                require(totalText <= MAX_TOTAL_TEXT) { "The backup contains too much text to import safely." }
                examples.add(LegacyExample(input, cleanResponse, item.optInt("strength", 0) <= 0))
            }
        }

        val facts = ArrayList<LegacyFact>()
        val legacyFacts = root.optJSONArray("facts")
        if (legacyFacts != null) {
            require(legacyFacts.length() <= MAX_FACTS) { "This backup contains too many facts." }
            for (i in 0 until legacyFacts.length()) {
                val fact = legacyFacts.optJSONObject(i) ?: continue
                val subject = fact.optString("subject", "").trim().take(200)
                val relation = fact.optString("relation", "is").trim().take(100)
                val value = fact.optString("object", "").trim().take(500)
                if (subject.isBlank() || value.isBlank()) continue
                totalText += subject.length + relation.length + value.length
                require(totalText <= MAX_TOTAL_TEXT) { "The backup contains too much text to import safely." }
                facts.add(LegacyFact(subject, relation.ifBlank { "is" }, value))
            }
        }

        val documents = ArrayList<LegacyDocument>()
        val legacyDocuments = root.optJSONArray("documents")
        if (legacyDocuments != null) {
            require(legacyDocuments.length() <= MAX_DOCUMENTS) { "This backup contains too many documents." }
            for (i in 0 until legacyDocuments.length()) {
                val document = legacyDocuments.optJSONObject(i) ?: continue
                val title = document.optString("title", "Imported notes").trim().take(120).ifBlank { "Imported notes ${i + 1}" }
                val text = when (val chunks = document.opt("chunks")) {
                    is org.json.JSONArray -> (0 until chunks.length()).joinToString("\n\n") { chunks.optString(it) }
                    is String -> chunks
                    else -> document.optString("text", "")
                }.trim()
                if (text.isBlank()) continue
                require(text.length <= AssistantStore.MAX_DOCUMENT_CHARS) { "Document “$title” exceeds the 250,000-character limit." }
                val allowed = (MAX_TOTAL_TEXT - totalText).coerceAtLeast(0)
                require(text.length <= allowed) { "The backup contains too much document text to import safely." }
                totalText += text.length
                documents.add(LegacyDocument(title, text))
            }
        }

        return LegacyImportPlan(
            sourceVersion = version,
            assistantName = root.optString("name", "").trim().take(40).ifBlank { null },
            examples = examples,
            facts = facts,
            documents = documents
        )
    }

    fun apply(plan: LegacyImportPlan, store: AssistantStore) = store.transaction {
        plan.examples.forEach { example ->
            val category = if (example.rejected) "correction" else "knowledge"
            val text = if (example.rejected) {
                "Rejected answer for “${example.input}”: ${example.response}. No replacement answer was present in the backup."
            } else {
                "When asked “${example.input}”, answer: ${example.response}"
            }
            store.addMemory(category, text, source = "legacy-v${plan.sourceVersion}", confirmed = true, importance = 2)
        }
        plan.facts.forEach { fact ->
            val personalSubject = fact.subject.contains("user", ignoreCase = true) ||
                fact.subject.contains("my ", ignoreCase = true) ||
                fact.subject.equals("me", ignoreCase = true)
            val category = if (personalSubject) "personal" else "knowledge"
            store.addMemory(category, "${fact.subject} ${fact.relation} ${fact.value}", source = "legacy-v${plan.sourceVersion}", confirmed = true, importance = 3)
        }
        plan.documents.forEach { document -> store.addDocument(document.title, document.text) }
    }
}

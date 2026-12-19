package com.seedzero.ai.commands

/** Stable application identity, deliberately independent of the imported model's authorship. */
object AssistantIdentity {
    const val NAME = "NOVA"
    const val SYSTEM = "SEED ZERO"
    const val TYPE = "Personal offline AI assistant"
    const val PLATFORM = "Android"

    fun answer(question: String, ownerName: String, modelName: String?): String? {
        val text = TextNormalizer.commandForm(question)
        return when (text) {
            "what is your name", "who are you", "what are you called", "tell me your name", "your name" ->
                "I'm NOVA, your personal AI assistant from SEED ZERO, running locally on Android."

            "who created you", "who made you", "who is your creator", "who developed you" -> {
                val owner = ownerName.trim().take(80)
                val creator = if (owner.isBlank()) "The app creator or owner has not been configured on this device." else "The configured app creator or owner is $owner."
                val model = modelName?.takeIf { it.isNotBlank() }?.let { " The imported language model is $it; its authorship is separate from the NOVA app." }.orEmpty()
                "I'm NOVA, the SEED ZERO personal offline Android assistant. $creator$model"
            }

            "what can you do", "what can you do for me", "what do you do" ->
                "I can answer with your locally imported model, use saved local memories and documents, read Android device information, and run supported phone actions such as flashlight, volume, brightness, alarms, timers, and opening apps after you confirm."

            "what model are you", "what is your model", "which model are you using", "what language model do you use" -> {
                val model = modelName?.takeIf { it.isNotBlank() }
                if (model == null) "I'm NOVA, the assistant app. No imported model metadata has been read yet; the assistant's identity does not depend on a model being loaded."
                else "I'm NOVA, the SEED ZERO assistant. The imported language model reports its name as $model. The model and the assistant app are separate."
            }

            else -> null
        }
    }
}

/** Deterministic conversational replies for common small-talk and acknowledgements. */
object OfflineConversationEngine {
    fun answer(input: String, previousAssistantReply: String? = null, hourOfDay: Int = 12): String? {
        val text = TextNormalizer.normalize(input)
        val compact = TextNormalizer.commandForm(input)
        val previous = previousAssistantReply.orEmpty()
        return when {
            compact in setOf("hello", "hi", "hey", "hello nova", "hi nova", "hey nova", "good morning", "good afternoon", "good evening") -> {
                if (previous.startsWith("Hello again", ignoreCase = true) || previous.startsWith("Welcome back", ignoreCase = true)) {
                    "Welcome back! What can I help with?"
                } else when {
                    compact == "good morning" -> "Good morning! What can I help with?"
                    compact == "good afternoon" -> "Good afternoon! What can I help with?"
                    compact == "good evening" -> "Good evening! What can I help with?"
                    previous.startsWith("Hello", ignoreCase = true) -> "Hello again! What can I help with?"
                    hourOfDay < 12 -> "Good morning! What can I help with?"
                    hourOfDay >= 18 -> "Good evening! What can I help with?"
                    else -> "Hello! What can I help with?"
                }
            }
            text in setOf("how are you", "how are you doing", "are you okay", "are you doing well") ->
                "I'm here and ready to help."
            text in setOf("thank you", "thanks", "thanks nova") -> "You're welcome."
            text in setOf("goodbye", "bye", "see you", "see you later") -> "Goodbye!"
            text in setOf("okay", "ok", "all right", "alright") -> "Okay."
            text in setOf("yes", "yeah", "yep", "yup") -> "Okay."
            text in setOf("no", "nope", "nah") -> "Understood."
            else -> null
        }
    }
}

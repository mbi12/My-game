package com.seedzero.ai.commands

import com.seedzero.ai.data.AssistantStore
import com.seedzero.ai.data.AppSettings
import com.seedzero.ai.data.MemoryRecord

/** Output from the mandatory offline-first route. Only ModelFallback may start neural inference. */
sealed interface MessageRoute {
    data class DeviceAction(val plan: ActionPlan) : MessageRoute
    data class LocalReply(val text: String) : MessageRoute
    data class ResolveDeviceConfirmation(val confirm: Boolean) : MessageRoute
    data class ResolveMemoryConfirmation(val confirm: Boolean) : MessageRoute
    data class ResolveForgetAllConfirmation(val confirm: Boolean) : MessageRoute
    data class ResolveDeleteMemoryConfirmation(val confirm: Boolean) : MessageRoute
    data class MemoryRequest(val command: MemoryCommand) : MessageRoute
    data object EmergencyStop : MessageRoute
    data object ModelFallback : MessageRoute
}

sealed interface MemoryCommand {
    data class Remember(val content: String) : MemoryCommand
    data object ForgetAll : MemoryCommand
    data class ForgetOne(val memory: MemoryRecord) : MemoryCommand
    data class AmbiguousForget(val matches: List<MemoryRecord>) : MemoryCommand
    data class NotFound(val query: String) : MemoryCommand
}

data class MessageRouteContext(
    val deviceSnapshot: DeviceSnapshot,
    val settings: AppSettings,
    val modelMetadataName: String?,
    val lastAssistantReply: String?,
    val hasPendingDeviceConfirmation: Boolean = false,
    val hasPendingMemoryConfirmation: Boolean = false,
    val hasPendingForgetAllConfirmation: Boolean = false,
    val hasPendingDeleteMemoryConfirmation: Boolean = false
)

/**
 * Deterministic route order: confirmation, stop, native device commands, routines, identity,
 * personal memory, taught answers, conversational patterns, local facts, then the model.
 */
class MessageRouter(
    private val actions: ActionRouter,
    private val store: AssistantStore
) {
    fun route(input: String, context: MessageRouteContext): MessageRoute {
        val normalized = TextNormalizer.normalize(input)
        val command = TextNormalizer.commandForm(input)

        if (context.hasPendingDeviceConfirmation) {
            return when {
                TextNormalizer.isAffirmative(input) -> MessageRoute.ResolveDeviceConfirmation(true)
                TextNormalizer.isNegative(input) || TextNormalizer.isEmergencyStop(input) -> MessageRoute.ResolveDeviceConfirmation(false)
                else -> MessageRoute.LocalReply("A device action is waiting for confirmation. Say yes to run it, or no to cancel it.")
            }
        }
        if (context.hasPendingMemoryConfirmation) {
            return when {
                TextNormalizer.isAffirmative(input) -> MessageRoute.ResolveMemoryConfirmation(true)
                TextNormalizer.isNegative(input) -> MessageRoute.ResolveMemoryConfirmation(false)
                else -> MessageRoute.LocalReply("A memory save is waiting for confirmation. Say yes to save it, or no to discard it.")
            }
        }
        if (context.hasPendingForgetAllConfirmation) {
            return when {
                TextNormalizer.isAffirmative(input) -> MessageRoute.ResolveForgetAllConfirmation(true)
                TextNormalizer.isNegative(input) -> MessageRoute.ResolveForgetAllConfirmation(false)
                else -> MessageRoute.LocalReply("Memory deletion is waiting for confirmation. Say yes to delete saved memories, or no to keep them.")
            }
        }
        if (context.hasPendingDeleteMemoryConfirmation) {
            return when {
                TextNormalizer.isAffirmative(input) -> MessageRoute.ResolveDeleteMemoryConfirmation(true)
                TextNormalizer.isNegative(input) -> MessageRoute.ResolveDeleteMemoryConfirmation(false)
                else -> MessageRoute.LocalReply("A memory deletion is waiting for confirmation. Say yes to delete it, or no to keep it.")
            }
        }

        if (TextNormalizer.isEmergencyStop(input)) return MessageRoute.EmergencyStop

        actions.prepareDeviceCommand(input)?.let { return MessageRoute.DeviceAction(it) }
        if (actions.needsClarification(input)) {
            return MessageRoute.LocalReply("Do you want the flashlight turned on or off? I haven't changed it.")
        }
        actions.prepareRoutine(input)?.let { return MessageRoute.DeviceAction(it) }
        MathEngine.answer(input)?.let { return MessageRoute.LocalReply(it) }

        AssistantIdentity.answer(normalized, context.settings.ownerName, context.modelMetadataName)?.let {
            return MessageRoute.LocalReply(it)
        }

        memoryCommand(input)?.let { return MessageRoute.MemoryRequest(it) }
        store.answerPersonalQuestion(normalized)?.let { return MessageRoute.LocalReply(it) }
        store.findTaughtResponse(normalized)?.let { return MessageRoute.LocalReply(it) }
        OfflineConversationEngine.answer(input, context.lastAssistantReply)?.let { return MessageRoute.LocalReply(it) }

        DeviceInfoRouter.answer(normalized, context.deviceSnapshot)?.let { return MessageRoute.LocalReply(it) }
        store.answerRelevantLocalKnowledge(normalized)?.let { return MessageRoute.LocalReply(it) }

        if (command in setOf("turn on", "turn off", "switch on", "switch off", "enable", "disable")) {
            return MessageRoute.LocalReply("Which device control do you mean? Please name the action, such as “turn on flashlight” or “set media volume to 40%”.")
        }
        return MessageRoute.ModelFallback
    }

    private fun memoryCommand(input: String): MemoryCommand? {
        val text = input.trim()
        val forgetAll = Regex("(?i)^(?:please\\s+)?(?:forget|delete|clear)\\s+(?:all\\s+)?(?:my\\s+)?memories(?:\\s+and\\s+facts)?[.!?]*$")
        if (forgetAll.matches(text)) return MemoryCommand.ForgetAll

        val forget = Regex("(?i)^(?:please\\s+)?forget\\s+(?:that\\s+)?(.{3,300})[.!?]*$").matchEntire(text)
        if (forget != null) {
            val needle = forget.groupValues[1].trim().trimEnd('.', '!', '?')
            val matches = store.memories().filter {
                it.content.equals(needle, ignoreCase = true) ||
                    (needle.length >= 15 && it.content.contains(needle, ignoreCase = true))
            }.take(5)
            return when (matches.size) {
                1 -> MemoryCommand.ForgetOne(matches.single())
                in 2..5 -> MemoryCommand.AmbiguousForget(matches)
                else -> MemoryCommand.NotFound(needle)
            }
        }

        val remember = Regex("(?i)^(?:please\\s+)?remember\\s+(?:that\\s+)?(.{3,1000})[.!?]*$").matchEntire(text)
        if (remember != null) {
            val content = remember.groupValues[1].trim().trimEnd('.', '!', '?')
            if (content.isNotBlank()) return MemoryCommand.Remember(content)
        }
        return null
    }
}

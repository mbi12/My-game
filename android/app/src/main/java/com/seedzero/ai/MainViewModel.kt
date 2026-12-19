package com.seedzero.ai

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.seedzero.ai.ai.LlamaEngine
import com.seedzero.ai.ai.ModelManager
import com.seedzero.ai.ai.ModelImportProgress
import com.seedzero.ai.ai.PromptBuilder
import com.seedzero.ai.commands.ActionExecution
import com.seedzero.ai.commands.ActionPlan
import com.seedzero.ai.commands.ActionRouter
import com.seedzero.ai.commands.DeviceController
import com.seedzero.ai.commands.DeviceInfoRouter
import com.seedzero.ai.commands.DeviceSnapshot
import com.seedzero.ai.commands.LaunchCandidate
import com.seedzero.ai.data.ActionRecord
import com.seedzero.ai.data.AppSettings
import com.seedzero.ai.data.AssistantPreferences
import com.seedzero.ai.data.AssistantStore
import com.seedzero.ai.data.ChatMessage
import com.seedzero.ai.data.Conversation
import com.seedzero.ai.data.LegacyBrainImporter
import com.seedzero.ai.data.LegacyImportPlan
import com.seedzero.ai.data.MemoryRecord
import com.seedzero.ai.data.StoredDocument
import com.seedzero.ai.data.StoredRoutine
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.util.Locale
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

 data class MainUiState(
    val screen: AppScreen = AppScreen.CHAT,
    val conversations: List<Conversation> = emptyList(),
    val selectedConversationId: Long = 0,
    val messages: List<ChatMessage> = emptyList(),
    val modelInfo: com.seedzero.ai.ai.ModelInfo = com.seedzero.ai.ai.ModelInfo(),
    val settings: AppSettings = AppSettings(),
    val generating: Boolean = false,
    val streamingText: String = "",
    val statusMessage: String = "",
    val statusIsError: Boolean = false,
    val importProgress: ModelImportProgress? = null,
    val importingModel: Boolean = false,
    val importingDocument: Boolean = false,
    val performanceSummary: String = "",
    val deviceSnapshot: DeviceSnapshot? = null,
    val actionPlan: ActionPlan? = null,
    val actionRequest: String = "",
    val actionBusy: Boolean = false,
    val modelMaintenanceBusy: Boolean = false,
    val actionPermission: String? = null,
    val actionSettings: String? = null,
    val actionAuthorizationStarted: Boolean = false,
    val actionChoices: List<LaunchCandidate> = emptyList(),
    val routineNextIndex: Int? = null,
    val memoryConfirmation: String? = null,
    val forgetAllConfirmation: Boolean = false,
    val memories: List<MemoryRecord> = emptyList(),
    val documents: List<StoredDocument> = emptyList(),
    val routines: List<StoredRoutine> = emptyList(),
    val actionHistory: List<ActionRecord> = emptyList(),
    val legacyPreview: LegacyImportPlan? = null,
    val confirmDeleteMemory: MemoryRecord? = null,
    val confirmDeleteDocument: StoredDocument? = null,
    val confirmDeleteConversation: Conversation? = null,
    val searchText: String = "",
    val searchResults: List<Pair<Conversation, ChatMessage>> = emptyList()
)

enum class AppScreen { CHAT, HISTORY, MEMORY, DOCUMENTS, ROUTINES, DEVICE, MODELS, SETTINGS }

/** Lifecycle-aware owner for every persistent assistant feature. */
class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val store = AssistantStore(application)
    private val preferences = AssistantPreferences(application)
    private val engine = LlamaEngine()
    private val modelManager = ModelManager(application, engine)
    private val device = DeviceController(application)
    private val actionRouter = ActionRouter(device, store)
    private val promptBuilder = PromptBuilder(store)
    private val mutableState = MutableStateFlow(MainUiState(settings = preferences.settings.value))
    val state: StateFlow<MainUiState> = mutableState.asStateFlow()
    @Volatile private var generationJob: Job? = null
    @Volatile private var modelImportJob: Job? = null
    @Volatile private var documentImportJob: Job? = null
    @Volatile private var memoryUnloadJob: Job? = null
    private var confirmedMemory: String? = null

    init {
        refreshAll()
        viewModelScope.launch { preferences.settings.collect { settings -> mutableState.update { it.copy(settings = settings) } } }
    }

    fun navigate(screen: AppScreen) {
        mutableState.update { it.copy(screen = screen, statusMessage = "", statusIsError = false) }
        if (screen == AppScreen.DEVICE) refreshDevice()
        if (screen == AppScreen.MEMORY) refreshMemories()
        if (screen == AppScreen.DOCUMENTS) refreshDocuments()
        if (screen == AppScreen.ROUTINES) refreshRoutines()
        if (screen == AppScreen.HISTORY) refreshHistory()
        if (screen == AppScreen.MODELS) refreshModel()
    }

    fun backToChat() = navigate(AppScreen.CHAT)

    private fun prepareForConversationSwitch(): Boolean {
        val current = state.value
        if (current.actionBusy && current.actionPlan != null) {
            setStatus("A confirmed Android action is still in progress. Wait for it to finish before switching conversations.", false)
            return false
        }
        if (current.actionPlan == null) return true
        val history = try {
            if (current.actionRequest.isNotBlank()) {
                store.logAction(current.actionRequest, "chat", "Cancelled because the conversation changed before execution.", "cancelled")
            }
            store.actionHistory()
        } catch (_: Exception) { current.actionHistory }
        mutableState.update { it.copy(
            actionPlan = null,
            actionRequest = "",
            actionBusy = false,
            actionPermission = null,
            actionSettings = null,
            actionAuthorizationStarted = false,
            actionChoices = emptyList(),
            routineNextIndex = null,
            actionHistory = history,
            statusMessage = "Pending device action cancelled because the conversation changed.",
            statusIsError = false
        ) }
        return true
    }

    fun newConversation() {
        if (state.value.generating) { stopGeneration(); return }
        if (!prepareForConversationSwitch()) return
        val id = store.newConversation()
        mutableState.update { it.copy(screen = AppScreen.CHAT, selectedConversationId = id, messages = emptyList(), streamingText = "", statusMessage = "") }
        refreshConversations()
    }

    fun selectConversation(id: Long) {
        if (state.value.generating) { stopGeneration(); return }
        if (!prepareForConversationSwitch()) return
        val conversation = store.listConversations().firstOrNull { it.id == id } ?: return
        mutableState.update { it.copy(screen = AppScreen.CHAT, selectedConversationId = id, messages = store.messages(id), streamingText = "", statusMessage = "") }
        refreshConversations()
        renameDefaultConversation(conversation)
    }

    private fun renameDefaultConversation(conversation: Conversation) {
        if (conversation.title == "New conversation") {
            val firstUser = store.messages(conversation.id).firstOrNull { it.role == "user" }?.content
            if (!firstUser.isNullOrBlank()) store.renameConversation(conversation.id, firstUser.take(48).replace('\n', ' '))
        }
    }

    fun submitMessage(rawText: String) {
        val text = rawText.trim().take(8_000)
        if (text.isBlank()) return
        val currentState = state.value
        if (currentState.generating) {
            setStatus("NOVA is still responding. Stop generation before sending another message.", error = false)
            return
        }
        if (currentState.actionBusy || currentState.importingModel || currentState.modelMaintenanceBusy || currentState.actionPlan != null) {
            setStatus("Wait for the model operation or pending device action to finish before sending another message.", error = false)
            return
        }
        val conversationId = currentState.selectedConversationId.takeIf { it > 0 } ?: store.ensureConversation()
        mutableState.update { it.copy(screen = AppScreen.CHAT, selectedConversationId = conversationId, statusMessage = "", statusIsError = false) }
        try {
            store.addMessage(conversationId, "user", text)
        } catch (error: Exception) {
            setStatus("Could not save this message locally: ${error.message ?: "storage error"}", true)
            return
        }
        refreshChat()

        if (handleMemoryRequest(conversationId, text)) return

        val snapshot = device.snapshot()
        DeviceInfoRouter.answer(text, snapshot)?.let { answer ->
            saveAssistantReply(conversationId, answer)
            return
        }

        actionRouter.prepare(text)?.let { plan ->
            mutableState.update { it.copy(actionPlan = plan, actionRequest = text, actionBusy = false, actionPermission = null, actionSettings = null, actionAuthorizationStarted = false, actionChoices = emptyList(), routineNextIndex = 0) }
            return
        }

        if (!LlamaEngine.available) {
            saveAssistantReply(conversationId, "The native llama.cpp engine is unavailable in this APK. No simulated reply was generated.")
            return
        }
        if (!modelManager.hasModel()) {
            saveAssistantReply(conversationId, "Import a compatible Qwen2.5 GGUF model in Models before asking NOVA to generate a reply. Your message is saved locally.")
            return
        }

        generate(conversationId, text, snapshot)
    }

    private fun generate(conversationId: Long, userText: String, snapshot: DeviceSnapshot) {
        val appSettings = state.value.settings
        val config = appSettings.generationConfig()
        engine.beginGenerationRequest()
        mutableState.update { it.copy(generating = true, streamingText = "", performanceSummary = "", statusMessage = "") }
        generationJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val turns = promptBuilder.build(conversationId, userText, config.contextTokens, appSettings.useSavedContext, snapshot)
                val loaded = modelManager.load()
                if (!loaded.loaded && !engine.isStopRequested) throw IllegalStateException(loaded.error ?: "Model could not be loaded.")
                val result = engine.generate(modelManager.modelPath(), turns, config) { delta ->
                    mutableState.update { current -> current.copy(streamingText = current.streamingText + delta) }
                }
                val reply = result.text
                withContext(Dispatchers.Main) {
                    if (reply.isNotBlank()) store.addMessage(conversationId, "assistant", reply)
                    val summary = if (result.tokens > 0) {
                        "${result.tokens} tokens · ${"%.1f".format(Locale.ROOT, result.tokensPerSecond)} tok/s including prompt processing · ${result.durationMs / 1_000.0}s"
                    } else ""
                    mutableState.update { current -> current.copy(
                        generating = false,
                        streamingText = "",
                        performanceSummary = summary,
                        statusMessage = when {
                            result.stopped && reply.isNotBlank() -> "Generation stopped. The partial reply was saved."
                            result.stopped -> "Generation stopped."
                            loaded.error != null -> loaded.error
                            else -> ""
                        },
                        statusIsError = false,
                        modelInfo = modelManager.info(),
                        messages = store.messages(conversationId),
                        conversations = store.listConversations(),
                        selectedConversationId = conversationId
                    ) }
                }
            } catch (cancelled: CancellationException) {
                withContext(Dispatchers.Main) {
                    mutableState.update { it.copy(generating = false, streamingText = "", statusMessage = "Generation cancelled.", statusIsError = false) }
                }
                throw cancelled
            } catch (error: Exception) {
                val stoppedBeforeInference = engine.isStopRequested
                if (stoppedBeforeInference) engine.finishCancelledRequest()
                withContext(Dispatchers.Main) {
                    if (stoppedBeforeInference) {
                        mutableState.update { it.copy(generating = false, streamingText = "", statusMessage = "Generation stopped.", statusIsError = false, modelInfo = modelManager.info()) }
                    } else {
                        val message = error.message ?: "Local inference failed."
                        try { store.addMessage(conversationId, "assistant", message) } catch (_: Exception) { }
                        mutableState.update { it.copy(generating = false, streamingText = "", statusMessage = message, statusIsError = true, messages = store.messages(conversationId)) }
                    }
                }
            } finally {
                generationJob = null
            }
        }
    }

    fun stopGeneration() {
        if (!state.value.generating) return
        engine.stop()
        setStatus("Stopping local generation…", false)
    }

    fun onHostBackgrounded() {
        if (state.value.generating) stopGeneration()
    }

    fun onMemoryPressure(level: Int) {
        if (memoryUnloadJob?.isActive == true) return
        if (state.value.generating) engine.stop()
        val message = when {
            level == android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN ->
                "NOVA is no longer visible. It stopped inference and unloaded any model in RAM; the model file and conversations remain stored."
            level >= android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND ->
                "Android requested memory for background apps. NOVA stopped inference and unloaded any model in RAM; the model file and conversations remain stored."
            else ->
                "Android reported critical memory pressure. NOVA stopped inference and unloaded any model in RAM; the model file and conversations remain stored."
        }
        mutableState.update { it.copy(modelMaintenanceBusy = true) }
        memoryUnloadJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val outcome = try {
                    modelManager.unload()
                    message to false
                } catch (error: Exception) {
                    "Android requested memory, but NOVA could not unload the model: ${error.message ?: "unknown error"}" to true
                }
                withContext(Dispatchers.Main) {
                    mutableState.update { it.copy(modelMaintenanceBusy = false, modelInfo = modelManager.info(), statusMessage = outcome.first, statusIsError = outcome.second) }
                }
            } finally {
                memoryUnloadJob = null
            }
        }
    }

    fun onHostResumed() {
        val current = state.value
        if (!current.actionAuthorizationStarted || current.actionPlan == null) return
        mutableState.update { it.copy(
            actionAuthorizationStarted = false,
            actionSettings = null,
            statusMessage = "Review the action again, then tap Confirm and run to apply it.",
            statusIsError = false
        ) }
    }

    fun confirmDeviceAction() {
        val plan = state.value.actionPlan ?: return
        performConfirmedAction(plan, state.value.routineNextIndex ?: 0)
    }

    private fun performConfirmedAction(plan: ActionPlan, routineStartIndex: Int) {
        if (state.value.actionBusy || state.value.generating || state.value.actionPlan != plan) return
        mutableState.update { it.copy(actionBusy = true, actionPermission = null, actionSettings = null, actionChoices = emptyList()) }
        viewModelScope.launch(Dispatchers.IO) {
            val result = try {
                actionRouter.execute(plan, routineStartIndex)
            } catch (error: Exception) {
                ActionExecution(error.message ?: "Android action failed.", false)
            }
            withContext(Dispatchers.Main) { handleActionResult(plan, routineStartIndex, result) }
        }
    }

    private fun handleActionResult(plan: ActionPlan, routineStartIndex: Int, result: ActionExecution) {
        if (result.appChoices.isNotEmpty()) {
            mutableState.update { it.copy(actionBusy = false, actionChoices = result.appChoices, routineNextIndex = result.routineNextIndex ?: routineStartIndex) }
            return
        }
        if (result.needsPermission != null) {
            mutableState.update { it.copy(actionBusy = false, actionPermission = result.needsPermission, statusMessage = result.message, statusIsError = false, routineNextIndex = result.routineNextIndex ?: routineStartIndex) }
            return
        }
        if (result.needsSettings != null) {
            mutableState.update { it.copy(actionBusy = false, actionSettings = result.needsSettings, statusMessage = result.message, statusIsError = false, routineNextIndex = result.routineNextIndex ?: routineStartIndex) }
            return
        }
        val history = try {
            if (plan.action !is com.seedzero.ai.commands.DeviceAction.Routine) {
                store.logAction(state.value.actionRequest, "chat", result.message, if (result.succeeded) "completed" else "failed")
            }
            store.actionHistory()
        } catch (_: Exception) { state.value.actionHistory }
        mutableState.update { it.copy(
            actionPlan = null,
            actionRequest = "",
            actionBusy = false,
            actionPermission = null,
            actionSettings = null,
            actionAuthorizationStarted = false,
            actionChoices = emptyList(),
            routineNextIndex = null,
            statusMessage = result.message,
            statusIsError = !result.succeeded,
            actionHistory = history
        ) }
    }

    fun grantActionPermissionResult(granted: Boolean) {
        val plan = state.value.actionPlan ?: return
        if (granted) performConfirmedAction(plan, state.value.routineNextIndex ?: 0)
        else {
            val message = "Permission was not granted. Android action was not run."
            val history = try {
                store.logAction(state.value.actionRequest, "chat", message, "permission denied")
                store.actionHistory()
            } catch (_: Exception) { state.value.actionHistory }
            mutableState.update { it.copy(actionPlan = null, actionRequest = "", actionPermission = null, actionAuthorizationStarted = false, actionChoices = emptyList(), statusMessage = message, statusIsError = false, routineNextIndex = null, actionHistory = history) }
        }
    }

    fun openActionSettings() {
        val action = state.value.actionSettings ?: return
        try {
            val intent = Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (action == android.provider.Settings.ACTION_MANAGE_WRITE_SETTINGS) intent.data = Uri.parse("package:${getApplication<Application>().packageName}")
            getApplication<Application>().startActivity(intent)
            mutableState.update { it.copy(actionAuthorizationStarted = true, actionSettings = null, statusMessage = "Return to NOVA after reviewing the Android setting.", statusIsError = false) }
        } catch (error: Exception) {
            mutableState.update { it.copy(actionSettings = null, statusMessage = error.message ?: "Could not open the required Android settings page.", statusIsError = true) }
        }
    }

    fun cancelDeviceAction() {
        if (state.value.actionBusy) return
        val request = state.value.actionRequest
        val history = try {
            if (request.isNotBlank()) store.logAction(request, "chat", "Cancelled before the action was applied.", "cancelled")
            store.actionHistory()
        } catch (_: Exception) { state.value.actionHistory }
        mutableState.update { it.copy(actionPlan = null, actionRequest = "", actionBusy = false, actionPermission = null, actionSettings = null, actionAuthorizationStarted = false, actionChoices = emptyList(), routineNextIndex = null, actionHistory = history, statusMessage = "Cancelled. No pending device action was run.", statusIsError = false) }
    }

    fun chooseActionApp(packageName: String) {
        if (state.value.actionBusy || state.value.generating) return
        val plan = state.value.actionPlan ?: return
        val nextIndex = state.value.routineNextIndex
        mutableState.update { it.copy(actionBusy = true, actionChoices = emptyList()) }
        viewModelScope.launch(Dispatchers.IO) {
            val result = try { actionRouter.chooseApp(packageName, plan, nextIndex) }
            catch (error: Exception) { ActionExecution(error.message ?: "Android could not open that app.", false) }
            withContext(Dispatchers.Main) { handleActionResult(plan, nextIndex ?: 0, result) }
        }
    }

    private fun handleMemoryRequest(conversationId: Long, text: String): Boolean {
        val normalized = text.trim()
        val forgetAll = Regex("(?i)^(?:please\\s+)?(?:forget|delete|clear)\\s+(?:all\\s+)?(?:my\\s+)?memories(?:\\s+and\\s+facts)?[.!?]?$")
        if (forgetAll.matches(normalized)) {
            mutableState.update { it.copy(forgetAllConfirmation = true) }
            return true
        }
        val forget = Regex("(?i)^(?:please\\s+)?forget\\s+(?:that\\s+)?(.{3,300})$").matchEntire(normalized)
        if (forget != null) {
            val needle = forget.groupValues[1].trim().trimEnd('.', '!', '?')
            val matches = store.memories().filter {
                it.content.equals(needle, ignoreCase = true) ||
                    (needle.length >= 15 && it.content.contains(needle, ignoreCase = true))
            }.take(5)
            when (matches.size) {
                1 -> {
                    mutableState.update { it.copy(confirmDeleteMemory = matches.single()) }
                    return true
                }
                in 2..5 -> {
                    mutableState.update { it.copy(screen = AppScreen.MEMORY, statusMessage = "Several memories may match. Choose the exact entry to delete.", statusIsError = false, memories = store.memories()) }
                    return true
                }
            }
        }
        val remember = Regex("(?i)^(?:please\\s+)?remember\\s+(?:that\\s+)?(.{3,1000})$").matchEntire(normalized)
        if (remember != null) {
            val content = remember.groupValues[1].trim().trimEnd('.', '!', '?')
            if (content.isNotBlank()) {
                confirmedMemory = content
                mutableState.update { it.copy(memoryConfirmation = content) }
                return true
            }
        }
        return false
    }

    fun confirmRemember() {
        val text = confirmedMemory ?: return
        try {
            val personal = Regex("(?i)\\b(my|i am|i'm|i live|i work|i prefer|i like|i have)\\b").containsMatchIn(text)
            store.addMemory(if (personal) "personal" else "knowledge", text, source = "user-confirmed", confirmed = true, importance = 4)
            confirmedMemory = null
            mutableState.update { it.copy(memoryConfirmation = null, memories = store.memories(), statusMessage = "Saved locally as a confirmed memory.", statusIsError = false) }
        } catch (error: Exception) {
            setStatus(error.message ?: "Could not save this memory.", true)
        }
    }

    fun addConfirmedMemory(category: String, content: String) {
        try {
            store.addMemory(category, content, source = "user-confirmed", confirmed = true, importance = 4)
            mutableState.update { it.copy(memories = store.memories(), statusMessage = "Saved locally as a confirmed memory.", statusIsError = false) }
        } catch (error: Exception) { setStatus(error.message ?: "Could not save this memory.", true) }
    }

    fun cancelRemember() {
        confirmedMemory = null
        mutableState.update { it.copy(memoryConfirmation = null, statusMessage = "Memory not saved.", statusIsError = false) }
    }

    fun requestForgetAll() { mutableState.update { it.copy(forgetAllConfirmation = true) } }

    fun confirmForgetAll() {
        store.clearMemories()
        mutableState.update { it.copy(forgetAllConfirmation = false, memories = emptyList(), statusMessage = "All saved memories were removed. Conversations and documents were kept.", statusIsError = false) }
    }

    fun cancelForgetAll() {
        mutableState.update { it.copy(forgetAllConfirmation = false, statusMessage = "Nothing was deleted.", statusIsError = false) }
    }

    fun requestDeleteMemory(memory: MemoryRecord) { mutableState.update { it.copy(confirmDeleteMemory = memory) } }
    fun cancelDeleteMemory() { mutableState.update { it.copy(confirmDeleteMemory = null) } }
    fun confirmDeleteMemory() {
        val item = state.value.confirmDeleteMemory ?: return
        store.deleteMemory(item.id)
        mutableState.update { it.copy(confirmDeleteMemory = null, memories = store.memories(), statusMessage = "Memory deleted.", statusIsError = false) }
    }

    fun importModel(uri: Uri) {
        if (state.value.importingModel || state.value.generating || state.value.actionBusy || state.value.modelMaintenanceBusy || state.value.actionPlan != null) return
        mutableState.update { it.copy(importingModel = true, importProgress = ModelImportProgress(0, 0), statusMessage = "", statusIsError = false) }
        modelImportJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val info = modelManager.import(uri) { progress -> mutableState.update { it.copy(importProgress = progress) } }
                withContext(NonCancellable + Dispatchers.Main) {
                    mutableState.update { it.copy(importingModel = false, importProgress = null, modelInfo = info, statusMessage = "Model file imported and checked. Tap Load to validate it with llama.cpp.", statusIsError = false) }
                }
            } catch (cancelled: CancellationException) {
                withContext(NonCancellable + Dispatchers.Main) { mutableState.update { it.copy(importingModel = false, importProgress = null, statusMessage = "Model import cancelled. The existing model was not replaced.", statusIsError = false) } }
                throw cancelled
            } catch (error: Exception) {
                withContext(Dispatchers.Main) {
                    mutableState.update { it.copy(importingModel = false, importProgress = null, modelInfo = modelManager.info(), statusMessage = error.message ?: "Model import failed.", statusIsError = true) }
                }
            } finally {
                modelImportJob = null
            }
        }
    }

    fun cancelModelImport() {
        if (state.value.importingModel) modelImportJob?.cancel()
    }

    fun loadModel() {
        if (state.value.generating || state.value.actionBusy || state.value.importingModel || state.value.modelMaintenanceBusy || state.value.actionPlan != null || !modelManager.hasModel()) return
        mutableState.update { it.copy(actionBusy = true, statusMessage = "Loading model into RAM…", statusIsError = false) }
        viewModelScope.launch(Dispatchers.IO) {
            val result = try { modelManager.load() } catch (error: Exception) {
                com.seedzero.ai.ai.ModelLoadResult(false, 0, error.message ?: "Model loading failed.")
            }
            withContext(Dispatchers.Main) {
                val message = result.error ?: if (result.loaded) {
                    "Model loaded in ${result.durationMs / 1_000.0}s. The first prompt may take longer."
                } else "Model load failed."
                mutableState.update { it.copy(actionBusy = false, modelInfo = modelManager.info(), statusMessage = message, statusIsError = !result.loaded) }
            }
        }
    }

    fun unloadModel() {
        if (state.value.generating || state.value.actionBusy || state.value.importingModel || state.value.modelMaintenanceBusy || state.value.actionPlan != null) return
        mutableState.update { it.copy(actionBusy = true, statusMessage = "Unloading model…", statusIsError = false) }
        viewModelScope.launch(Dispatchers.IO) {
            val result = try { modelManager.unload() to false } catch (error: Exception) { (error.message ?: "Could not unload model.") to true }
            withContext(Dispatchers.Main) { mutableState.update { it.copy(actionBusy = false, modelInfo = modelManager.info(), statusMessage = result.first, statusIsError = result.second) } }
        }
    }

    fun deleteModel() {
        if (state.value.generating || state.value.actionBusy || state.value.importingModel || state.value.modelMaintenanceBusy || state.value.actionPlan != null) return
        mutableState.update { it.copy(actionBusy = true) }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val message = modelManager.delete()
                withContext(Dispatchers.Main) { mutableState.update { it.copy(actionBusy = false, modelInfo = modelManager.info(), statusMessage = message, statusIsError = false) } }
            } catch (error: Exception) {
                withContext(Dispatchers.Main) { mutableState.update { it.copy(actionBusy = false, statusMessage = error.message ?: "Could not delete model.", statusIsError = true) } }
            }
        }
    }

    fun updateSettings(transform: (AppSettings) -> AppSettings) { preferences.update(transform) }

    fun importTextDocument(uri: Uri) {
        if (state.value.importingDocument) return
        mutableState.update { it.copy(importingDocument = true, statusMessage = "", statusIsError = false) }
        documentImportJob = viewModelScope.launch(Dispatchers.IO) {
            val currentJob = coroutineContext[Job]
            try {
                val name = getApplication<Application>().contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }.orEmpty()
                val extension = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
                require(extension in setOf("txt", "md", "markdown", "json", "csv", "log")) { "Choose a plain-text .txt, .md, .json, .csv, or .log document. PDF and image OCR are not bundled in this offline build." }
                val input = getApplication<Application>().contentResolver.openInputStream(uri) ?: error("Android could not open the document.")
                val bytes = input.use { source ->
                    val out = ByteArrayOutputStream()
                    val buffer = ByteArray(8_192)
                    var total = 0
                    while (true) {
                        currentJob?.ensureActive()
                        val count = source.read(buffer)
                        if (count < 0) break
                        if (count == 0) continue
                        total += count
                        require(total <= MAX_DOCUMENT_BYTES) { "Text documents are limited to 1 MB per import." }
                        out.write(buffer, 0, count)
                    }
                    out.toByteArray()
                }
                val decoder = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                val text = decoder.decode(ByteBuffer.wrap(bytes)).toString().removePrefix("\uFEFF")
                require(text.length <= AssistantStore.MAX_DOCUMENT_CHARS) { "Text documents are limited to 250,000 characters." }
                currentJob?.ensureActive()
                val id = store.addDocument(name.substringBeforeLast('.', name).ifBlank { "Imported document" }, text)
                store.logAction("Import document ${name.take(100)}", "document", "Stored locally as document $id.", "completed")
                withContext(NonCancellable + Dispatchers.Main) { mutableState.update { it.copy(importingDocument = false, documents = store.documents(), statusMessage = "Imported ${name.ifBlank { "document" }} as searchable local text.", statusIsError = false) } }
            } catch (cancelled: CancellationException) {
                withContext(NonCancellable + Dispatchers.Main) { mutableState.update { it.copy(importingDocument = false, statusMessage = "Document import cancelled.", statusIsError = false) } }
                throw cancelled
            } catch (error: Exception) {
                withContext(Dispatchers.Main) { mutableState.update { it.copy(importingDocument = false, statusMessage = error.message ?: "Document import failed.", statusIsError = true) } }
            } finally {
                documentImportJob = null
            }
        }
    }

    fun cancelDocumentImport() {
        if (state.value.importingDocument) documentImportJob?.cancel()
    }

    fun requestDeleteDocument(document: StoredDocument) { mutableState.update { it.copy(confirmDeleteDocument = document) } }
    fun cancelDeleteDocument() { mutableState.update { it.copy(confirmDeleteDocument = null) } }
    fun confirmDeleteDocument() {
        val document = state.value.confirmDeleteDocument ?: return
        store.deleteDocument(document.id)
        mutableState.update { it.copy(confirmDeleteDocument = null, documents = store.documents(), statusMessage = "Document deleted. It will no longer be included in local context.", statusIsError = false) }
    }

    fun previewLegacyImport(uri: Uri) {
        mutableState.update { it.copy(statusMessage = "", statusIsError = false) }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val input = getApplication<Application>().contentResolver.openInputStream(uri) ?: error("Android could not open the JSON file.")
                val text = input.use { source ->
                    val output = ByteArrayOutputStream()
                    val buffer = ByteArray(8_192)
                    var total = 0
                    while (true) {
                        val count = source.read(buffer)
                        if (count < 0) break
                        total += count
                        require(total <= MAX_LEGACY_BYTES) { "Legacy backups are limited to 20 MB." }
                        output.write(buffer, 0, count)
                    }
                    output.toString(Charsets.UTF_8.name())
                }
                val plan = LegacyBrainImporter.parse(text)
                withContext(Dispatchers.Main) { mutableState.update { it.copy(legacyPreview = plan) } }
            } catch (error: Exception) {
                withContext(Dispatchers.Main) { mutableState.update { it.copy(statusMessage = error.message ?: "Legacy JSON could not be read.", statusIsError = true) } }
            }
        }
    }

    fun confirmLegacyImport() {
        val plan = state.value.legacyPreview ?: return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                LegacyBrainImporter.apply(plan, store)
                store.logAction("Import Seed Zero v${plan.sourceVersion} backup", "legacy-import", "${plan.positiveExamples} examples, ${plan.rejectedExamples} corrections, ${plan.facts.size} facts, ${plan.documents.size} documents imported.", "completed")
                withContext(Dispatchers.Main) { mutableState.update { it.copy(legacyPreview = null, memories = store.memories(), documents = store.documents(), statusMessage = "Legacy backup imported into local searchable memories and documents. The old neural weights were not loaded.", statusIsError = false) } }
            } catch (error: Exception) {
                withContext(Dispatchers.Main) { mutableState.update { it.copy(legacyPreview = null, statusMessage = error.message ?: "Legacy import failed.", statusIsError = true) } }
            }
        }
    }

    fun cancelLegacyImport() { mutableState.update { it.copy(legacyPreview = null, statusMessage = "Legacy import cancelled. Nothing was changed.", statusIsError = false) } }

    fun saveRoutine(name: String, commands: List<String>) {
        try {
            require(commands.all { actionRouter.isValidRoutineStep(it) }) { "Each step must be an explicit supported action, such as “Turn on flashlight” or “Set media volume to 40%”." }
            val id = store.saveRoutine(name, commands)
            store.logAction("Save routine ${name.take(60)}", "routine", "Saved $id locally. Running a routine always needs confirmation.", "completed")
            mutableState.update { it.copy(routines = store.routines(), statusMessage = "Routine saved. Running it will always require your confirmation.", statusIsError = false) }
        } catch (error: Exception) { setStatus(error.message ?: "Routine could not be saved.", true) }
    }

    fun setRoutineEnabled(routine: StoredRoutine, enabled: Boolean) {
        store.setRoutineEnabled(routine.id, enabled)
        refreshRoutines()
    }

    fun deleteRoutine(routine: StoredRoutine) {
        store.deleteRoutine(routine.id)
        mutableState.update { it.copy(routines = store.routines(), statusMessage = "Routine deleted.", statusIsError = false) }
    }

    fun deleteConversation(conversation: Conversation) {
        if (state.value.generating) { stopGeneration(); return }
        mutableState.update { it.copy(confirmDeleteConversation = conversation) }
    }
    fun cancelDeleteConversation() { mutableState.update { it.copy(confirmDeleteConversation = null) } }
    fun confirmDeleteConversation() {
        if (state.value.generating) { stopGeneration(); return }
        if (!prepareForConversationSwitch()) return
        val conversation = state.value.confirmDeleteConversation ?: return
        store.deleteConversation(conversation.id)
        val next = store.listConversations().firstOrNull() ?: return
        mutableState.update { it.copy(confirmDeleteConversation = null, conversations = store.listConversations(), selectedConversationId = next.id, messages = store.messages(next.id), statusMessage = "Conversation and its messages deleted.", statusIsError = false) }
    }

    fun clearConversationHistory() {
        if (state.value.generating) { stopGeneration(); return }
        if (!prepareForConversationSwitch()) return
        store.clearConversationHistory()
        val next = store.listConversations().first()
        mutableState.update { it.copy(conversations = listOf(next), selectedConversationId = next.id, messages = emptyList(), statusMessage = "Conversation history cleared. Memories and documents were kept.", statusIsError = false) }
    }

    fun renameConversation(conversation: Conversation, name: String) {
        val clean = name.trim().take(100)
        if (clean.isBlank()) return
        store.renameConversation(conversation.id, clean)
        refreshConversations()
    }

    fun setSearchText(text: String) {
        mutableState.update { it.copy(searchText = text) }
        if (text.isBlank()) mutableState.update { it.copy(searchResults = emptyList()) }
        else viewModelScope.launch(Dispatchers.IO) {
            val result = store.searchMessages(text)
            mutableState.update { current -> if (current.searchText == text) current.copy(searchResults = result) else current }
        }
    }

    fun openSearchResult(conversationId: Long) = selectConversation(conversationId)

    fun setFeedback(message: ChatMessage, value: Int) {
        store.setFeedback(message.id, value)
        refreshChat()
        setStatus(if (value > 0) "Thanks. This feedback is stored only on this device." else "Feedback saved locally. You can add a confirmed correction to Memories.", false)
    }

    fun refreshDevice() {
        try { mutableState.update { it.copy(deviceSnapshot = device.snapshot(), actionHistory = store.actionHistory()) } }
        catch (error: Exception) { setStatus(error.message ?: "Could not read Android device status.", true) }
    }

    fun refreshModel() { mutableState.update { it.copy(modelInfo = modelManager.info()) } }
    private fun refreshChat() {
        val id = state.value.selectedConversationId
        if (id > 0) mutableState.update { it.copy(messages = store.messages(id), conversations = store.listConversations()) }
    }
    private fun refreshConversations() { mutableState.update { it.copy(conversations = store.listConversations()) } }
    private fun refreshMemories() { mutableState.update { it.copy(memories = store.memories()) } }
    private fun refreshDocuments() { mutableState.update { it.copy(documents = store.documents()) } }
    private fun refreshRoutines() { mutableState.update { it.copy(routines = store.routines()) } }
    private fun refreshHistory() { mutableState.update { it.copy(conversations = store.listConversations(), actionHistory = store.actionHistory()) } }
    private fun refreshAll() {
        val conversationId = store.ensureConversation()
        mutableState.update { it.copy(
            selectedConversationId = conversationId,
            conversations = store.listConversations(),
            messages = store.messages(conversationId),
            modelInfo = modelManager.info(),
            memories = store.memories(),
            documents = store.documents(),
            routines = store.routines(),
            actionHistory = store.actionHistory(),
            deviceSnapshot = device.snapshot()
        ) }
    }

    private fun saveAssistantReply(conversationId: Long, reply: String) {
        try {
            store.addMessage(conversationId, "assistant", reply)
            mutableState.update { it.copy(messages = store.messages(conversationId), conversations = store.listConversations(), statusMessage = "", statusIsError = false) }
        } catch (error: Exception) { setStatus(error.message ?: "Could not save the reply locally.", true) }
    }

    private fun setStatus(message: String, error: Boolean) { mutableState.update { it.copy(statusMessage = message, statusIsError = error) } }

    override fun onCleared() {
        engine.release()
        super.onCleared()
        store.close()
    }

    companion object {
        const val MAX_DOCUMENT_BYTES = 1_048_576
        const val MAX_LEGACY_BYTES = 20 * 1_048_576
    }
}

package com.seedzero.ai

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.seedzero.ai.ai.BenchmarkReport
import com.seedzero.ai.ai.BenchmarkResult
import com.seedzero.ai.ai.ChatTurn
import com.seedzero.ai.ai.LlamaEngine
import com.seedzero.ai.ai.ModelManager
import com.seedzero.ai.ai.ModelImportProgress
import com.seedzero.ai.ai.NativeGenerationMetrics
import com.seedzero.ai.ai.PromptBuilder
import com.seedzero.ai.commands.ActionExecution
import com.seedzero.ai.commands.ActionPlan
import com.seedzero.ai.accessibility.NovaAccessibilityBridge
import com.seedzero.ai.commands.ActionRouter
import com.seedzero.ai.commands.DeviceController
import com.seedzero.ai.commands.FileAgent
import com.seedzero.ai.commands.DuplicateFileGroup
import com.seedzero.ai.commands.DeviceSnapshot
import com.seedzero.ai.commands.ExecutionMode
import com.seedzero.ai.commands.ExecutionPolicyManager
import com.seedzero.ai.commands.AuthorizedFolder
import com.seedzero.ai.commands.ManagedFile
import com.seedzero.ai.commands.LaunchCandidate
import com.seedzero.ai.commands.MessageRoute
import com.seedzero.ai.commands.MessageRouteContext
import com.seedzero.ai.commands.MessageRouter
import com.seedzero.ai.commands.MemoryCommand
import com.seedzero.ai.commands.TextNormalizer
import com.seedzero.ai.core.memory.LifelongMemoryEngine
import com.seedzero.ai.core.memory.MemoryCore
import com.seedzero.ai.core.memory.PersonalFactImporter
import com.seedzero.ai.core.memory.PersonalFactStore
import com.seedzero.ai.core.memory.PersonalImportCandidate
import com.seedzero.ai.core.memory.StoredPersonalFact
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
import com.seedzero.ai.voice.OfflineSpeechModelInfo
import com.seedzero.ai.voice.VoskModelStore
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class FileOperationProgress(
    val completedFiles: Int,
    val totalFiles: Int,
    val currentFileName: String,
    val bytesProcessed: Long,
    val expectedBytes: Long?,
    val operation: String
)

data class MainUiState(
    val screen: AppScreen = AppScreen.CHAT,
    val conversations: List<Conversation> = emptyList(),
    val selectedConversationId: Long = 0,
    val messages: List<ChatMessage> = emptyList(),
    val modelInfo: com.seedzero.ai.ai.ModelInfo = com.seedzero.ai.ai.ModelInfo(),
    val settings: AppSettings = AppSettings(),
    val generating: Boolean = false,
    val processingMessage: Boolean = false,
    val benchmarking: Boolean = false,
    val benchmarkResults: List<BenchmarkResult> = emptyList(),
    val benchmarkRecommendation: Int? = null,
    val lastModelLoadMs: Long = 0,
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
    val actionConfirmationRequired: Boolean = true,
    val executionMode: ExecutionMode = ExecutionMode.MANUAL,
    val installedApps: List<LaunchCandidate> = emptyList(),
    val authorizedFolders: List<AuthorizedFolder> = emptyList(),
    val fileResults: List<ManagedFile> = emptyList(),
    val duplicateFileGroups: List<DuplicateFileGroup> = emptyList(),
    val duplicateSearchComplete: Boolean = false,
    val selectedFileUris: Set<String> = emptySet(),
    val fileQuery: String = "",
    val fileSearchContents: Boolean = false,
    val fileOperationBusy: Boolean = false,
    val fileOperationProgress: FileOperationProgress? = null,
    val filePreview: Pair<String, String>? = null,
    val offlineSpeechModel: OfflineSpeechModelInfo? = null,
    val speechModelInUse: Boolean = false,
    val accessibilityConsentAccepted: Boolean = false,
    val accessibilityServiceEnabled: Boolean = false,
    val importingSpeechModel: Boolean = false,
    val deletingSpeechModel: Boolean = false,
    val speechModelImportBytes: Long = 0,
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
    val searchResults: List<Pair<Conversation, ChatMessage>> = emptyList(),
    // NOVA 5.0 Module 02: structured, owner-controlled personal knowledge.
    val personalFacts: List<StoredPersonalFact> = emptyList(),
    val personalFactHistory: List<StoredPersonalFact> = emptyList(),
    val personalFactHistoryLabel: String? = null,
    val confirmForgetFact: StoredPersonalFact? = null,
    val confirmClearPersonalFacts: Boolean = false,
    val personalImportCandidates: List<PersonalImportCandidate> = emptyList(),
    val personalImportSelected: Set<Long> = emptySet(),
    val personalImportReview: Boolean = false,
    val personalImportBusy: Boolean = false
)

enum class AppScreen { CHAT, HISTORY, MEMORY, DOCUMENTS, FILES, ROUTINES, DEVICE, MODELS, SETTINGS }

/** Lifecycle-aware owner for every persistent assistant feature. */
class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val store = AssistantStore(application)
    private val preferences = AssistantPreferences(application)
    private val engine = LlamaEngine()
    private val modelManager = ModelManager(application, engine)
    private val device = DeviceController(application)
    private val executionPolicy = ExecutionPolicyManager(application)
    private val fileAgent = FileAgent(application)
    private val voskModelStore = VoskModelStore(application)
    private val actionRouter = ActionRouter(device, store)
    private val messageRouter = MessageRouter(actionRouter, store)
    private val promptBuilder = PromptBuilder(store)
    private val memoryCore = MemoryCore(store)
    private val personalFactStore = PersonalFactStore(store)
    private val personalFactImporter = PersonalFactImporter(store)
    private val lifelongMemoryEngine = LifelongMemoryEngine(store)
    private val mutableState = MutableStateFlow(MainUiState(settings = preferences.settings.value, executionMode = executionPolicy.mode()))
    val state: StateFlow<MainUiState> = mutableState.asStateFlow()
    @Volatile private var generationJob: Job? = null
    @Volatile private var messageProcessingJob: Job? = null
    @Volatile private var modelImportJob: Job? = null
    @Volatile private var documentImportJob: Job? = null
    @Volatile private var memoryUnloadJob: Job? = null
    @Volatile private var modelIdleUnloadJob: Job? = null
    @Volatile private var fileOperationJob: Job? = null
    @Volatile private var speechModelImportJob: Job? = null
    @Volatile private var speechModelStoreRevision = 0L
    private var speechModelUseSessionId: Long? = null
    private val submissionInFlight = AtomicBoolean(false)
    private var confirmedMemory: String? = null

    init {
        refreshAll()
        viewModelScope.launch { preferences.settings.collect { settings -> mutableState.update { it.copy(settings = settings) } } }
    }

    fun navigate(screen: AppScreen) {
        mutableState.update { it.copy(screen = screen, statusMessage = "", statusIsError = false) }
        if (screen == AppScreen.DEVICE) { refreshDevice(); refreshApps(); refreshRoutines() }
        if (screen == AppScreen.FILES) refreshAuthorizedFolders()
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
            actionConfirmationRequired = true,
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
        if (state.value.processingMessage) { setStatus("Wait for the current message to finish routing before switching conversations.", false); return }
        if (!prepareForConversationSwitch()) return
        val id = store.newConversation()
        clearConversationCache()
        mutableState.update { it.copy(screen = AppScreen.CHAT, selectedConversationId = id, messages = emptyList(), streamingText = "", statusMessage = "", performanceSummary = "") }
        refreshConversations()
    }

    fun selectConversation(id: Long) {
        if (state.value.generating) { stopGeneration(); return }
        if (state.value.processingMessage) { setStatus("Wait for the current message to finish routing before switching conversations.", false); return }
        if (!prepareForConversationSwitch()) return
        val conversation = store.listConversations().firstOrNull { it.id == id } ?: return
        clearConversationCache()
        mutableState.update { it.copy(screen = AppScreen.CHAT, selectedConversationId = id, messages = store.messages(id), streamingText = "", statusMessage = "", performanceSummary = "") }
        refreshConversations()
        renameDefaultConversation(conversation)
    }

    private fun clearConversationCache() {
        if (!engine.isLoaded || engine.isGenerating) return
        viewModelScope.launch(Dispatchers.IO) { try { engine.clearConversationCache() } catch (_: Exception) { } }
    }

    private fun renameDefaultConversation(conversation: Conversation) {
        if (conversation.title == "New conversation") {
            val firstUser = store.messages(conversation.id).firstOrNull { it.role == "user" }?.content
            if (!firstUser.isNullOrBlank()) store.renameConversation(conversation.id, firstUser.take(48).replace('\n', ' '))
        }
    }

    /**
     * NOVA 5.0 Module 01: deterministic recall is an ordinary chat answer, so it never pre-empts
     * emergency stop, a pending device/memory confirmation, or an in-flight action control flow.
     */
    private fun recallAllowed(current: MainUiState): Boolean =
        current.actionPlan == null &&
            current.memoryConfirmation == null &&
            !current.forgetAllConfirmation &&
            current.confirmDeleteMemory == null

    /**
     * Module 02 routing order: an explicit device command always outranks personal memory, so a
     * preference statement can never be consumed as automation and vice versa.
     */
    private fun isExplicitDeviceCommand(text: String): Boolean = try {
        actionRouter.prepareDeviceCommand(text) != null ||
            actionRouter.needsClarification(text) ||
            actionRouter.prepareRoutine(text) != null
    } catch (_: Exception) { false }

    fun submitMessage(rawText: String) {
        val text = rawText.trim().take(8_000)
        if (text.isBlank()) return
        val initial = state.value

        // An emergency stop is handled before ordinary busy-state guards and never reaches inference.
        if (TextNormalizer.isEmergencyStop(text) && (initial.generating || initial.processingMessage || initial.benchmarking)) {
            stopGeneration()
            return
        }
        if (initial.generating) {
            setStatus("NOVA is still responding. Stop generation before sending another message.", false)
            return
        }
        if (initial.processingMessage || !submissionInFlight.compareAndSet(false, true)) {
            setStatus("This message is already being processed.", false)
            return
        }
        if (initial.actionBusy || initial.importingModel || initial.importingSpeechModel || initial.deletingSpeechModel ||
            initial.importingDocument || initial.fileOperationBusy || initial.modelMaintenanceBusy || initial.benchmarking) {
            submissionInFlight.set(false)
            setStatus("Wait for the current Android, file, document, or model operation to finish before sending another message.", false)
            return
        }

        modelIdleUnloadJob?.cancel()
        val conversationId = initial.selectedConversationId.takeIf { it > 0 } ?: store.ensureConversation()
        val requestStarted = System.nanoTime()
        mutableState.update {
            it.copy(screen = AppScreen.CHAT, selectedConversationId = conversationId, processingMessage = true,
                statusMessage = "", statusIsError = false, performanceSummary = "")
        }

        messageProcessingJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val currentUserMessageId = store.addMessage(conversationId, "user", text)

                // NOVA 5.0 Module 01: deterministic conversation recall runs ahead of command
                // routing, knowledge fallbacks and neural inference. Recalled text is answered
                // directly and is never fed back into the router or executed as a command.
                // Module 02 routing order: explicit device commands outrank every memory route.
                val explicitDeviceCommand = isExplicitDeviceCommand(text)
                val recallStarted = System.nanoTime()
                val recallResult = if (recallAllowed(initial) && !explicitDeviceCommand) {
                    memoryCore.process(
                        conversationId = conversationId,
                        currentMessageId = currentUserMessageId,
                        userText = text
                    )
                } else null
                if (recallResult != null) {
                    val recallMs = elapsedMs(recallStarted)
                    // Persist and display only if the originating conversation still exists, so a
                    // concurrent deletion can never surface this answer in another chat.
                    val persisted = try {
                        if (store.listConversations().any { it.id == conversationId }) {
                            store.addMessage(conversationId, "assistant", recallResult.answer)
                            true
                        } else false
                    } catch (_: Exception) { false }
                    val messages = if (persisted) {
                        try { store.messages(conversationId) } catch (_: Exception) { initial.messages }
                    } else initial.messages
                    val conversations = try { store.listConversations() } catch (_: Exception) { initial.conversations }
                    withContext(Dispatchers.Main) {
                        mutableState.update { current -> current.copy(
                            processingMessage = false,
                            messages = if (persisted) messages else current.messages,
                            conversations = conversations,
                            selectedConversationId = if (persisted) conversationId else current.selectedConversationId,
                            performanceSummary = if (persisted) {
                                "Memory recall · ${recallMs}ms · ${recallResult.method} · model not invoked."
                            } else {
                                "Memory recall discarded because the conversation changed."
                            },
                            statusMessage = if (persisted) "" else "The conversation changed before this answer could be saved, so it was not shown.",
                            statusIsError = false
                        ) }
                    }
                    scheduleModelIdleUnload()
                    return@launch
                }

                // NOVA 5.0 Module 02: lifelong personal memory. Resolved deterministically,
                // without a prompt, without the command router and without neural inference.
                val personalStarted = System.nanoTime()
                val settingsAtSubmit = initial.settings
                val personalResult = if (explicitDeviceCommand) null else {
                    lifelongMemoryEngine.process(
                        conversationId = conversationId,
                        currentMessageId = currentUserMessageId,
                        userText = text,
                        memoryEnabled = settingsAtSubmit.personalMemoryEnabled,
                        privateMode = settingsAtSubmit.memoryPrivateMode,
                        canWrite = {
                            val live = state.value.settings
                            live.personalMemoryEnabled && !live.memoryPrivateMode
                        }
                    )
                }
                if (personalResult != null) {
                    val personalMs = elapsedMs(personalStarted)
                    coroutineContext.ensureActive()
                    val persisted = try {
                        if (store.listConversations().any { it.id == conversationId }) {
                            store.addMessage(conversationId, "assistant", personalResult.answer)
                            true
                        } else false
                    } catch (_: Exception) { false }
                    val messages = if (persisted) {
                        try { store.messages(conversationId) } catch (_: Exception) { initial.messages }
                    } else initial.messages
                    val conversations = try { store.listConversations() } catch (_: Exception) { initial.conversations }
                    val facts = if (persisted && personalResult.changed) {
                        try { personalFactStore.latestFacts() } catch (_: Exception) { initial.personalFacts }
                    } else initial.personalFacts
                    withContext(Dispatchers.Main) {
                        mutableState.update { current -> current.copy(
                            processingMessage = false,
                            messages = if (persisted) messages else current.messages,
                            conversations = conversations,
                            selectedConversationId = if (persisted) conversationId else current.selectedConversationId,
                            personalFacts = facts,
                            performanceSummary = if (persisted) {
                                "Lifelong memory · ${personalMs}ms · ${personalResult.method} · model not invoked."
                            } else {
                                "Lifelong memory answer discarded because the conversation changed."
                            },
                            statusMessage = if (persisted) "" else "The conversation changed before this answer could be saved, so it was not shown.",
                            statusIsError = false
                        ) }
                    }
                    scheduleModelIdleUnload()
                    return@launch
                }

                val snapshot = device.snapshot()
                val lastAssistant = initial.messages.lastOrNull { it.role == "assistant" }?.content
                val route = messageRouter.route(
                    text,
                    MessageRouteContext(
                        deviceSnapshot = snapshot,
                        settings = initial.settings,
                        modelMetadataName = modelManager.info().metadataName.takeIf { it.isNotBlank() },
                        lastAssistantReply = lastAssistant,
                        hasPendingDeviceConfirmation = initial.actionPlan != null,
                        hasPendingMemoryConfirmation = initial.memoryConfirmation != null,
                        hasPendingForgetAllConfirmation = initial.forgetAllConfirmation,
                        hasPendingDeleteMemoryConfirmation = initial.confirmDeleteMemory != null
                    )
                )

                var localReply: String? = null
                when (route) {
                    is MessageRoute.LocalReply -> localReply = route.text
                    is MessageRoute.MemoryRequest -> when (val command = route.command) {
                        is MemoryCommand.Remember -> confirmedMemory = command.content
                        MemoryCommand.ForgetAll -> Unit
                        is MemoryCommand.ForgetOne -> Unit
                        is MemoryCommand.AmbiguousForget -> Unit
                        is MemoryCommand.NotFound -> localReply = "I couldn't find a saved memory matching “${command.query.take(120)}”. No memory was deleted."
                    }
                    else -> Unit
                }
                if (route is MessageRoute.ModelFallback) {
                    localReply = when {
                        !LlamaEngine.available -> "The native llama.cpp engine is unavailable in this APK. Your message is saved locally; no simulated or cloud reply was generated."
                        !modelManager.hasModel() -> "Import a compatible GGUF model in Models before asking NOVA to generate a reply. This message and your local memories remain saved."
                        else -> null
                    }
                }
                if (localReply != null) store.addMessage(conversationId, "assistant", localReply)

                val messages = store.messages(conversationId)
                val conversations = store.listConversations()
                val routingMs = elapsedMs(requestStarted)
                val shouldGenerate = route is MessageRoute.ModelFallback && localReply == null
                withContext(Dispatchers.Main) {
                    mutableState.update { current -> current.copy(
                        processingMessage = false,
                        messages = messages,
                        conversations = conversations,
                        selectedConversationId = conversationId,
                        deviceSnapshot = snapshot,
                        performanceSummary = when (route) {
                            is MessageRoute.DeviceAction -> "Device command routed locally in ${routingMs}ms · model not invoked."
                            is MessageRoute.ModelFallback -> if (shouldGenerate) "Preparing local inference…" else "Offline fallback · ${routingMs}ms · model not invoked."
                            else -> "Offline response · ${routingMs}ms · model not invoked."
                        },
                        statusMessage = "",
                        statusIsError = false
                    ) }
                    when (route) {
                        is MessageRoute.DeviceAction -> {
                            val policy = executionPolicy.automaticDecision(route.plan, state.value.executionMode)
                            val autoRun = policy.automatic
                            mutableState.update { it.copy(
                                actionPlan = route.plan,
                                actionRequest = text,
                                actionBusy = false,
                                actionConfirmationRequired = !autoRun,
                                actionPermission = null,
                                actionSettings = null,
                                actionAuthorizationStarted = false,
                                actionChoices = emptyList(),
                                routineNextIndex = 0,
                                statusMessage = if (autoRun) "" else policy.reason.takeIf { state.value.executionMode != ExecutionMode.MANUAL }.orEmpty(),
                                statusIsError = false
                            ) }
                            if (autoRun) performConfirmedAction(route.plan, 0)
                        }
                        is MessageRoute.ResolveDeviceConfirmation -> if (route.confirm) confirmDeviceAction() else cancelDeviceAction()
                        is MessageRoute.ResolveMemoryConfirmation -> if (route.confirm) confirmRemember() else cancelRemember()
                        is MessageRoute.ResolveForgetAllConfirmation -> if (route.confirm) confirmForgetAll() else cancelForgetAll()
                        is MessageRoute.ResolveDeleteMemoryConfirmation -> if (route.confirm) confirmDeleteMemory() else cancelDeleteMemory()
                        is MessageRoute.MemoryRequest -> when (val command = route.command) {
                            is MemoryCommand.Remember -> mutableState.update { it.copy(memoryConfirmation = command.content) }
                            MemoryCommand.ForgetAll -> mutableState.update { it.copy(forgetAllConfirmation = true) }
                            is MemoryCommand.ForgetOne -> mutableState.update { it.copy(confirmDeleteMemory = command.memory) }
                            is MemoryCommand.AmbiguousForget -> mutableState.update { it.copy(
                                screen = AppScreen.MEMORY,
                                statusMessage = "Several memories may match. Choose the exact entry to delete.",
                                statusIsError = false,
                                memories = store.memories()
                            ) }
                            is MemoryCommand.NotFound -> Unit
                        }
                        MessageRoute.EmergencyStop -> setStatus("There is no active generation to stop.", false)
                        else -> Unit
                    }
                    if (shouldGenerate) generate(conversationId, text, snapshot, requestStarted, currentUserMessageId)
                }
                if (!shouldGenerate) scheduleModelIdleUnload()
            } catch (cancelled: CancellationException) {
                withContext(NonCancellable + Dispatchers.Main) {
                    mutableState.update { current -> current.copy(
                        processingMessage = false,
                        messages = try { store.messages(conversationId) } catch (_: Exception) { current.messages },
                        statusMessage = "Current message processing was cancelled.",
                        statusIsError = false
                    ) }
                }
                throw cancelled
            } catch (error: Exception) {
                withContext(Dispatchers.Main) {
                    val message = error.message ?: "NOVA could not process this message locally."
                    mutableState.update { it.copy(
                        processingMessage = false,
                        statusMessage = message,
                        statusIsError = true,
                        messages = try { store.messages(conversationId) } catch (_: Exception) { it.messages }
                    ) }
                }
            } finally {
                messageProcessingJob = null
                submissionInFlight.set(false)
                if (state.value.processingMessage) mutableState.update { it.copy(processingMessage = false) }
            }
        }
    }

    private fun generate(conversationId: Long, userText: String, snapshot: DeviceSnapshot, requestStarted: Long, currentUserMessageId: Long) {
        val appSettings = state.value.settings
        val config = appSettings.generationConfig()
        engine.beginGenerationRequest()
        modelIdleUnloadJob?.cancel()
        mutableState.update { it.copy(processingMessage = false, generating = true, streamingText = "", performanceSummary = "", statusMessage = "") }
        generationJob = viewModelScope.launch(Dispatchers.IO) {
            var loadMs = 0L
            var promptBuildMs = 0L
            var fitCheckMs = 0L
            var clippedInput = false
            try {
                val loaded = modelManager.load()
                loadMs = loaded.durationMs
                if (!loaded.loaded && !engine.isStopRequested) throw IllegalStateException(loaded.error ?: "Model could not be loaded.")
                if (engine.isStopRequested) throw CancellationException("Generation stopped before prompt construction.")

                val buildStarted = System.nanoTime()
                var modelInput = userText
                var builtPrompt = promptBuilder.build(
                    conversationId, userText, config.contextTokens, appSettings.useSavedContext, snapshot,
                    config.conversationTurns, appSettings.ownerName, modelManager.info().metadataName,
                    currentTextOverride = modelInput, fastResponseMode = config.fastResponseMode,
                    currentMessageId = currentUserMessageId
                )
                var turns = builtPrompt.turns
                var promptContext = builtPrompt.localContext
                promptBuildMs += elapsedMs(buildStarted)

                val fitStarted = System.nanoTime()
                var promptTokens = engine.countPromptTokens(turns)
                val promptBudget = config.contextTokens - config.maxTokens
                while (promptTokens > promptBudget) {
                    if (engine.isStopRequested) throw CancellationException("Generation stopped while fitting the prompt.")
                    if (trimOldestHistory(turns)) {
                        promptTokens = engine.countPromptTokens(turns)
                        continue
                    }
                    val contextIndex = turns.lastIndex - 1
                    if (contextIndex > 0 && turns[contextIndex].role == "system") {
                        turns.removeAt(contextIndex)
                        if (contextIndex == turns.lastIndex) promptContext = ""
                        promptTokens = engine.countPromptTokens(turns)
                        continue
                    }
                    if (modelInput.length > 1) {
                        modelInput = modelInput.take((modelInput.length / 2).coerceAtLeast(1))
                        clippedInput = true
                        val rebuildStarted = System.nanoTime()
                        builtPrompt = promptBuilder.build(
                            conversationId, userText, config.contextTokens, appSettings.useSavedContext, snapshot,
                            historyTurns = 0, ownerName = appSettings.ownerName,
                            modelMetadataName = modelManager.info().metadataName,
                            currentTextOverride = modelInput, fastResponseMode = config.fastResponseMode,
                            currentMessageId = currentUserMessageId
                        )
                        turns = builtPrompt.turns
                        promptContext = builtPrompt.localContext
                        promptBuildMs += elapsedMs(rebuildStarted)
                        promptTokens = engine.countPromptTokens(turns)
                        continue
                    }
                    throw IllegalStateException("The fixed NOVA prompt alone does not fit this model's configured token budget.")
                }
                fitCheckMs = elapsedMs(fitStarted)
                if (promptTokens + config.maxTokens > config.contextTokens) {
                    throw IllegalStateException("Prompt exceeded the configured context after token-based trimming. Reduce the reply limit or shorten the request.")
                }
                if (!store.setPromptContext(currentUserMessageId, promptContext, builtPrompt.contextRevision)) {
                    // A memory/document/message mutation raced with retrieval. Do not feed that
                    // now-stale context (including older per-message context) to this request.
                    val fallbackBuildStarted = System.nanoTime()
                    builtPrompt = promptBuilder.build(
                        conversationId, userText, config.contextTokens, memoryEnabled = false, deviceSnapshot = snapshot,
                        historyTurns = 0, ownerName = appSettings.ownerName,
                        modelMetadataName = modelManager.info().metadataName,
                        currentTextOverride = modelInput, fastResponseMode = config.fastResponseMode,
                        currentMessageId = currentUserMessageId
                    )
                    promptBuildMs += elapsedMs(fallbackBuildStarted)
                    turns = builtPrompt.turns
                    promptContext = ""
                    val fallbackFitStarted = System.nanoTime()
                    promptTokens = engine.countPromptTokens(turns)
                    fitCheckMs += elapsedMs(fallbackFitStarted)
                    if (promptTokens + config.maxTokens > config.contextTokens) {
                        throw IllegalStateException("The request no longer fits after saved context changed. Shorten it or reduce the reply limit and try again.")
                    }
                }

                val pending = StringBuilder()
                var lastUiFlush = 0L
                fun flushStreaming(force: Boolean = false) {
                    val chunk = synchronized(pending) {
                        if (pending.isEmpty() || (!force && System.nanoTime() - lastUiFlush < 40_000_000L)) ""
                        else pending.toString().also { pending.setLength(0) }
                    }
                    if (chunk.isNotEmpty()) {
                        lastUiFlush = System.nanoTime()
                        mutableState.update { current ->
                            if (current.selectedConversationId == conversationId && current.generating) {
                                current.copy(streamingText = current.streamingText + chunk)
                            } else current
                        }
                    }
                }
                val result = engine.generate(modelManager.modelPath(), conversationId, turns, config) { delta ->
                    synchronized(pending) { pending.append(delta) }
                    flushStreaming()
                }
                flushStreaming(force = true)
                val reply = result.text
                if (reply.isNotBlank()) store.addMessage(conversationId, "assistant", reply)
                val completionSnapshot = try { device.snapshot() } catch (_: Exception) { snapshot }
                val summary = buildPerformanceSummary(
                    loadMs, promptBuildMs, fitCheckMs, result.metrics, elapsedMs(requestStarted), completionSnapshot, clippedInput
                )
                withContext(Dispatchers.Main) {
                    mutableState.update { current -> current.copy(
                        generating = false,
                        streamingText = "",
                        performanceSummary = summary,
                        statusMessage = when {
                            result.stopped && reply.isNotBlank() -> "Generation stopped. The partial reply was saved."
                            result.stopped -> "Generation stopped."
                            loaded.error != null -> loaded.error
                            clippedInput -> "The request was shortened to fit the model's actual token budget."
                            else -> ""
                        },
                        statusIsError = false,
                        modelInfo = modelManager.info(),
                        deviceSnapshot = completionSnapshot,
                        lastModelLoadMs = loadMs,
                        messages = store.messages(conversationId),
                        conversations = store.listConversations(),
                        selectedConversationId = conversationId
                    ) }
                }
                scheduleModelIdleUnload()
            } catch (cancelled: CancellationException) {
                withContext(Dispatchers.Main) {
                    mutableState.update { it.copy(generating = false, streamingText = "", statusMessage = "Generation stopped before a reply was produced.", statusIsError = false) }
                }
                scheduleModelIdleUnload()
                if (!engine.isStopRequested) throw cancelled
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
                scheduleModelIdleUnload()
            } finally {
                generationJob = null
            }
        }
    }

    private fun trimOldestHistory(turns: MutableList<ChatTurn>): Boolean {
        if (turns.size <= 2) return false
        val currentIndex = turns.lastIndex
        val contextIndex = if (currentIndex > 1 && turns[currentIndex - 1].role == "system") currentIndex - 1 else currentIndex
        if (contextIndex <= 1) return false
        val first = turns.removeAt(1)
        if (first.role == "user" && turns.size > 2 && turns[1].role == "assistant") turns.removeAt(1)
        return true
    }

    private fun buildPerformanceSummary(
        modelLoadMs: Long,
        promptBuildMs: Long,
        fitCheckMs: Long,
        metrics: NativeGenerationMetrics,
        totalResponseMs: Long,
        snapshot: DeviceSnapshot,
        clippedInput: Boolean
    ): String {
        val processedTokens = (metrics.promptTokens - metrics.reusedPrefixTokens).coerceAtLeast(0)
        val promptRate = if (metrics.promptProcessingMs > 0) processedTokens * 1_000.0 / metrics.promptProcessingMs else 0.0
        val batteryTemperature = snapshot.batteryTemperatureC?.let { "${"%.1f".format(Locale.ROOT, it)}°C" } ?: "unavailable"
        return buildString {
            append("Model load ").append(modelLoadMs).append("ms · prompt build ").append(promptBuildMs).append("ms · token fit ").append(fitCheckMs).append("ms · ")
            append(metrics.promptTokens).append(" prompt tokens · context init ").append(metrics.contextCreationMs).append("ms · format ").append(metrics.promptFormattingMs)
            append("ms · tokenize ").append(metrics.promptTokenizationMs).append("ms · prefill ").append(metrics.promptProcessingMs).append("ms")
            if (processedTokens > 0) append(" (").append("%.1f".format(Locale.ROOT, promptRate)).append(" new tok/s)")
            append(" · TTFT ").append(metrics.timeToFirstTokenMs).append("ms · generation ").append(metrics.generatedTokens).append(" tokens / ")
            append(metrics.generationMs).append("ms (").append("%.2f".format(Locale.ROOT, metrics.generationTokensPerSecond)).append(" tok/s)")
            append(" · total ").append(totalResponseMs).append("ms · KV prefix reused ").append(metrics.reusedPrefixTokens).append(" tokens")
            append(" · free RAM ").append(formatBytes(snapshot.availableRamBytes)).append(" · app PSS ").append(formatBytes(snapshot.appPssBytes))
            append(" · battery temp ").append(batteryTemperature).append(" · thermal ").append(snapshot.thermalStatus)
            if (clippedInput) append(" · request clipped to token budget")
        }
    }

    private fun formatBytes(bytes: Long): String {
        if (bytes < 0) return "unavailable"
        if (bytes < 1_024) return "$bytes B"
        val units = arrayOf("KB", "MB", "GB", "TB")
        var value = bytes.toDouble()
        var unit = -1
        while (value >= 1_024 && unit < units.lastIndex) { value /= 1_024; unit++ }
        return "%.1f %s".format(Locale.ROOT, value, units[unit])
    }

    private fun elapsedMs(startedNanos: Long): Long = ((System.nanoTime() - startedNanos) / 1_000_000L).coerceAtLeast(1L)

    fun stopGeneration() {
        val current = state.value
        if (!current.generating && !current.processingMessage && !current.benchmarking) return
        if (current.processingMessage && !current.generating && !current.benchmarking) {
            messageProcessingJob?.cancel(CancellationException("Message processing stopped by the user."))
        }
        engine.stop()
        setStatus(when {
            current.benchmarking -> "Stopping the on-device benchmark…"
            current.processingMessage && !current.generating -> "Stopping message processing…"
            else -> "Stopping local generation…"
        }, false)
    }

    fun onHostBackgrounded() {
        if (state.value.generating || state.value.processingMessage || state.value.benchmarking) stopGeneration()
    }

    fun onMemoryPressure(level: Int) {
        if (memoryUnloadJob?.isActive == true) return
        if (state.value.generating || state.value.processingMessage || state.value.benchmarking) stopGeneration()
        modelIdleUnloadJob?.cancel()
        val message = when {
            level >= android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND ->
                "Android requested memory for background apps. NOVA stopped inference and unloaded its model from RAM; the private model file and conversations remain stored."
            else ->
                "Android reported low or critical memory pressure. NOVA stopped inference and unloaded its model from RAM; the private model file and conversations remain stored."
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

    fun refreshAccessibilityStatus() {
        val app = getApplication<Application>()
        mutableState.update { it.copy(
            accessibilityConsentAccepted = NovaAccessibilityBridge.isConsentAccepted(app),
            accessibilityServiceEnabled = NovaAccessibilityBridge.isServiceEnabled(app)
        ) }
    }

    fun setAccessibilityConsent(accepted: Boolean) {
        NovaAccessibilityBridge.setConsentAccepted(getApplication(), accepted)
        refreshAccessibilityStatus()
    }

    fun openDownloads() {
        try {
            getApplication<Application>().startActivity(Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (error: Exception) {
            mutableState.update { it.copy(statusMessage = "Android could not open Downloads. Use your device's file manager instead.", statusIsError = true) }
        }
    }

    fun openAccessibilitySettings() {
        try {
            getApplication<Application>().startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (error: Exception) {
            mutableState.update { it.copy(statusMessage = error.message ?: "Could not open Android accessibility settings.", statusIsError = true) }
        }
    }

    fun onHostResumed() {
        refreshAccessibilityStatus()
        val current = state.value
        if (current.actionPlan == null || !current.actionAuthorizationStarted) return
        // Returning from Android settings is never treated as consent to apply the change.
        mutableState.update { it.copy(
            actionAuthorizationStarted = false,
            actionSettings = null,
            actionConfirmationRequired = true,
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
                store.logAction(state.value.actionRequest, "chat", result.historyMessage ?: result.message, if (result.succeeded) "completed" else "failed")
            }
            store.actionHistory()
        } catch (_: Exception) { state.value.actionHistory }
        mutableState.update { it.copy(
            actionPlan = null,
            actionRequest = "",
            actionBusy = false,
            actionConfirmationRequired = true,
            actionPermission = null,
            actionSettings = null,
            actionAuthorizationStarted = false,
            actionChoices = emptyList(),
            routineNextIndex = null,
            statusMessage = result.message,
            statusIsError = !result.succeeded,
            fileResults = if (plan.action is com.seedzero.ai.commands.DeviceAction.FileSearch) result.fileResults.orEmpty() else result.fileResults ?: it.fileResults,
            fileQuery = (plan.action as? com.seedzero.ai.commands.DeviceAction.FileSearch)?.query ?: it.fileQuery,
            fileSearchContents = if (plan.action is com.seedzero.ai.commands.DeviceAction.FileSearch) false else it.fileSearchContents,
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
            mutableState.update { it.copy(actionPlan = null, actionRequest = "", actionConfirmationRequired = true, actionPermission = null, actionAuthorizationStarted = false, actionChoices = emptyList(), statusMessage = message, statusIsError = false, routineNextIndex = null, actionHistory = history) }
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
        mutableState.update { it.copy(actionPlan = null, actionRequest = "", actionBusy = false, actionConfirmationRequired = true, actionPermission = null, actionSettings = null, actionAuthorizationStarted = false, actionChoices = emptyList(), routineNextIndex = null, actionHistory = history, statusMessage = "Cancelled. No pending device action was run.", statusIsError = false) }
    }

    fun chooseActionApp(packageName: String, rememberChoice: Boolean = false) {
        if (state.value.actionBusy || state.value.generating) return
        val plan = state.value.actionPlan ?: return
        val nextIndex = state.value.routineNextIndex
        mutableState.update { it.copy(actionBusy = true, actionChoices = emptyList()) }
        viewModelScope.launch(Dispatchers.IO) {
            val result = try { actionRouter.chooseApp(packageName, plan, nextIndex, rememberChoice) }
            catch (error: Exception) { ActionExecution(error.message ?: "Android could not open that app.", false) }
            withContext(Dispatchers.Main) { handleActionResult(plan, nextIndex ?: 0, result) }
        }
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
        mutableState.update { it.copy(forgetAllConfirmation = false) }
        viewModelScope.launch(Dispatchers.IO) {
            val cleared = try { store.clearMemories(); true } catch (_: Exception) { false }
            val removedFacts = try { personalFactStore.forgetAll() } catch (_: Exception) { 0 }
            withContext(Dispatchers.Main) {
                mutableState.update { it.copy(
                    memories = if (cleared) emptyList() else it.memories,
                    personalFacts = emptyList(),
                    statusMessage = buildString {
                        append(if (cleared) "All saved memories were removed." else "Saved memories could not be cleared.")
                        if (removedFacts > 0) append(" $removedFacts structured personal facts were also removed.")
                        append(" Conversations and documents were kept.")
                    },
                    statusIsError = !cleared
                ) }
            }
        }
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

    // ---- NOVA 5.0 Module 02: structured personal knowledge (owner-controlled) ----

    fun setPersonalMemoryEnabled(enabled: Boolean) {
        preferences.update { it.copy(personalMemoryEnabled = enabled) }
        setStatus(
            if (enabled) "Personal memory is on. Supported statements such as “My favorite animal is a Lion” are learned locally."
            else "Personal memory is off. Personal facts are neither learned nor recalled.",
            false
        )
    }

    fun setMemoryPrivateMode(enabled: Boolean) {
        preferences.update { it.copy(memoryPrivateMode = enabled) }
        setStatus(
            if (enabled) "Private mode is on. Personal knowledge is neither read nor written."
            else "Private mode is off. Personal knowledge is available again.",
            false
        )
    }

    fun showPersonalFactHistory(fact: StoredPersonalFact) {
        viewModelScope.launch(Dispatchers.IO) {
            val history = try { personalFactStore.history(fact.key) } catch (_: Exception) { emptyList() }
            withContext(Dispatchers.Main) {
                mutableState.update { it.copy(personalFactHistory = history, personalFactHistoryLabel = fact.label) }
            }
        }
    }

    fun dismissPersonalFactHistory() {
        mutableState.update { it.copy(personalFactHistory = emptyList(), personalFactHistoryLabel = null) }
    }

    fun correctPersonalFact(key: String, newValue: String) {
        val value = newValue.trim().take(100)
        if (value.isBlank()) { setStatus("Enter a value before saving.", true); return }
        viewModelScope.launch(Dispatchers.IO) {
            val saved = try { personalFactStore.correctValue(key, value) } catch (_: Exception) { false }
            val facts = try { personalFactStore.latestFacts() } catch (_: Exception) { emptyList() }
            withContext(Dispatchers.Main) {
                mutableState.update { it.copy(
                    personalFacts = facts,
                    statusMessage = if (saved) "Personal fact updated. The earlier value is kept in history." else "That value could not be saved. Use a short, clear value such as “a tiger”.",
                    statusIsError = !saved
                ) }
            }
        }
    }

    fun requestForgetPersonalFact(fact: StoredPersonalFact) {
        mutableState.update { it.copy(confirmForgetFact = fact) }
    }

    fun cancelForgetPersonalFact() {
        mutableState.update { it.copy(confirmForgetFact = null) }
    }

    fun confirmForgetPersonalFact() {
        val fact = state.value.confirmForgetFact ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val removed = try { personalFactStore.forgetFact(fact.key) } catch (_: Exception) { 0 }
            val facts = try { personalFactStore.latestFacts() } catch (_: Exception) { emptyList() }
            withContext(Dispatchers.Main) {
                mutableState.update { it.copy(
                    confirmForgetFact = null,
                    personalFacts = facts,
                    statusMessage = if (removed > 0) "Forgot your ${fact.label} and its $removed stored version(s). Chat messages were not deleted." else "Nothing was removed.",
                    statusIsError = false
                ) }
            }
        }
    }

    fun requestClearPersonalFacts() {
        mutableState.update { it.copy(confirmClearPersonalFacts = true) }
    }

    fun cancelClearPersonalFacts() {
        mutableState.update { it.copy(confirmClearPersonalFacts = false) }
    }

    fun confirmClearPersonalFacts() {
        mutableState.update { it.copy(confirmClearPersonalFacts = false) }
        viewModelScope.launch(Dispatchers.IO) {
            val removed = try { personalFactStore.forgetAll() } catch (_: Exception) { 0 }
            withContext(Dispatchers.Main) {
                mutableState.update { it.copy(
                    personalFacts = emptyList(),
                    statusMessage = if (removed > 0) "Cleared $removed structured personal facts. Chat messages and saved memories were kept." else "No structured personal facts were stored.",
                    statusIsError = false
                ) }
            }
        }
    }

    fun requestPersonalFactImport() {
        if (state.value.personalImportBusy) return
        mutableState.update { it.copy(
            personalImportBusy = true,
            personalImportReview = false,
            personalImportCandidates = emptyList(),
            personalImportSelected = emptySet(),
            statusMessage = "Scanning your own messages for supported personal statements…",
            statusIsError = false
        ) }
        viewModelScope.launch(Dispatchers.IO) {
            val candidates = try { personalFactImporter.scanCandidates() } catch (_: Exception) { emptyList() }
            withContext(Dispatchers.Main) {
                mutableState.update { it.copy(
                    personalImportBusy = false,
                    personalImportCandidates = candidates,
                    personalImportSelected = candidates.map { candidate -> candidate.messageId }.toSet(),
                    personalImportReview = candidates.isNotEmpty(),
                    statusMessage = if (candidates.isEmpty()) "No new personal statements were found in your chats."
                    else "${candidates.size} candidate personal facts found. Review them before importing.",
                    statusIsError = false
                ) }
            }
        }
    }

    fun togglePersonalImportCandidate(messageId: Long) {
        mutableState.update { current ->
            val next = current.personalImportSelected.toMutableSet()
            if (!next.add(messageId)) next.remove(messageId)
            current.copy(personalImportSelected = next)
        }
    }

    fun cancelPersonalFactImport() {
        mutableState.update { it.copy(
            personalImportReview = false,
            personalImportCandidates = emptyList(),
            personalImportSelected = emptySet(),
            statusMessage = "Nothing was imported.",
            statusIsError = false
        ) }
    }

    fun confirmPersonalFactImport() {
        val current = state.value
        val selected = current.personalImportCandidates.filter { it.messageId in current.personalImportSelected }
        if (selected.isEmpty()) { setStatus("Select at least one candidate, or cancel the import.", true); return }
        mutableState.update { it.copy(personalImportReview = false, personalImportBusy = true) }
        viewModelScope.launch(Dispatchers.IO) {
            val counts = try { personalFactImporter.importSelected(selected) } catch (_: Exception) { emptyMap() }
            val facts = try { personalFactStore.latestFacts() } catch (_: Exception) { emptyList() }
            val summary = counts.entries.joinToString(", ") { "${it.key.name.lowercase(Locale.ROOT)} ${it.value}" }
            withContext(Dispatchers.Main) {
                mutableState.update { it.copy(
                    personalImportBusy = false,
                    personalImportCandidates = emptyList(),
                    personalImportSelected = emptySet(),
                    personalFacts = facts,
                    statusMessage = if (summary.isBlank()) "Nothing was imported." else "Imported: $summary. Newer confirmed values were not replaced.",
                    statusIsError = false
                ) }
            }
        }
    }

    fun importModel(uri: Uri) {
        if (state.value.importingModel || state.value.importingSpeechModel || state.value.generating || state.value.processingMessage || state.value.benchmarking || state.value.actionBusy || state.value.modelMaintenanceBusy || state.value.actionPlan != null || state.value.fileOperationBusy) return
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
        if (state.value.generating || state.value.processingMessage || state.value.benchmarking || state.value.actionBusy || state.value.importingModel || state.value.importingSpeechModel || state.value.modelMaintenanceBusy || state.value.actionPlan != null || !modelManager.hasModel()) return
        engine.beginGenerationRequest()
        modelIdleUnloadJob?.cancel()
        mutableState.update { it.copy(actionBusy = true, statusMessage = "Loading model into RAM…", statusIsError = false) }
        viewModelScope.launch(Dispatchers.IO) {
            val result = try { modelManager.load() } catch (error: Exception) {
                com.seedzero.ai.ai.ModelLoadResult(false, 0, error.message ?: "Model loading failed.")
            }
            withContext(Dispatchers.Main) {
                val message = result.error ?: if (result.loaded) {
                    "Model loaded in ${result.durationMs}ms. The model will stay warm until the inactivity timeout."
                } else "Model load failed."
                mutableState.update { it.copy(actionBusy = false, modelInfo = modelManager.info(), lastModelLoadMs = result.durationMs, statusMessage = message, statusIsError = !result.loaded) }
            }
            if (result.loaded) scheduleModelIdleUnload()
        }
    }

    fun unloadModel() {
        if (state.value.generating || state.value.processingMessage || state.value.benchmarking || state.value.actionBusy || state.value.importingModel || state.value.importingSpeechModel || state.value.modelMaintenanceBusy || state.value.actionPlan != null) return
        modelIdleUnloadJob?.cancel()
        mutableState.update { it.copy(actionBusy = true, statusMessage = "Unloading model…", statusIsError = false) }
        viewModelScope.launch(Dispatchers.IO) {
            val result = try { modelManager.unload() to false } catch (error: Exception) { (error.message ?: "Could not unload model.") to true }
            withContext(Dispatchers.Main) { mutableState.update { it.copy(actionBusy = false, modelInfo = modelManager.info(), statusMessage = result.first, statusIsError = result.second) } }
        }
    }

    fun deleteModel() {
        if (state.value.generating || state.value.processingMessage || state.value.benchmarking || state.value.actionBusy || state.value.importingModel || state.value.importingSpeechModel || state.value.modelMaintenanceBusy || state.value.actionPlan != null) return
        modelIdleUnloadJob?.cancel()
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

    fun selectPerformanceProfile(profile: String) {
        updateSettings { current -> AppSettings.forProfile(profile, current) }
    }

    fun useRecommendedThreads() {
        val threads = state.value.benchmarkRecommendation ?: return
        updateSettings { it.copy(performanceProfile = "custom", cpuThreads = threads) }
    }

    fun benchmarkModel() {
        val current = state.value
        if (current.generating || current.processingMessage || current.benchmarking || current.actionBusy || current.importingModel || current.importingSpeechModel || current.modelMaintenanceBusy || current.actionPlan != null || !modelManager.hasModel()) return
        engine.beginGenerationRequest()
        modelIdleUnloadJob?.cancel()
        mutableState.update { it.copy(benchmarking = true, benchmarkResults = emptyList(), benchmarkRecommendation = null, statusMessage = "Loading the model if needed, then measuring 2, 3 and 4 CPU threads…", statusIsError = false) }
        viewModelScope.launch(Dispatchers.IO) {
            val load = try { modelManager.load() } catch (error: Exception) {
                com.seedzero.ai.ai.ModelLoadResult(false, 0, error.message ?: "Model loading failed.")
            }
            val report: BenchmarkReport? = if (load.loaded) {
                try { engine.benchmark() } catch (error: Exception) {
                    BenchmarkReport(emptyList(), null, false, error.message ?: "Benchmark failed.")
                }
            } else null
            withContext(Dispatchers.Main) {
                val message = when {
                    !load.loaded -> load.error ?: "Model could not be loaded for benchmarking."
                    report?.completed == true -> "Benchmark completed on this device using two fixed-prompt trials per thread count. Results are measurements, not guarantees."
                    else -> report?.message ?: "Benchmark did not complete."
                }
                mutableState.update { it.copy(
                    benchmarking = false,
                    benchmarkResults = report?.results.orEmpty(),
                    benchmarkRecommendation = report?.recommendedThreads,
                    modelInfo = modelManager.info(),
                    lastModelLoadMs = load.durationMs,
                    statusMessage = message,
                    statusIsError = !load.loaded || report?.results.isNullOrEmpty()
                ) }
            }
            if (load.loaded) scheduleModelIdleUnload()
        }
    }

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        val previous = preferences.settings.value
        preferences.update(transform)
        val next = preferences.settings.value
        mutableState.update { it.copy(settings = next) }
        if (previous.useSavedContext != next.useSavedContext) store.clearPromptContexts()
        if (modelManager.info().loaded) scheduleModelIdleUnload()
    }

    private fun scheduleModelIdleUnload() {
        modelIdleUnloadJob?.cancel()
        val timeout = state.value.settings.modelInactivityTimeoutSeconds
        if (timeout <= 0 || state.value.modelMaintenanceBusy || !modelManager.info().loaded) return
        modelIdleUnloadJob = viewModelScope.launch {
            delay(timeout * 1_000L)
            val current = state.value
            if (current.generating || current.processingMessage || current.benchmarking || current.actionBusy || current.importingModel || current.importingSpeechModel || current.modelMaintenanceBusy) {
                scheduleModelIdleUnload()
                return@launch
            }
            mutableState.update { it.copy(modelMaintenanceBusy = true) }
            val message = withContext(Dispatchers.IO) {
                try {
                    modelManager.unload()
                    "Model unloaded from RAM after ${timeout}s of inactivity. The model file and local data are unchanged." to false
                } catch (error: Exception) {
                    "NOVA could not unload the inactive model: ${error.message ?: "unknown error"}" to true
                }
            }
            mutableState.update { it.copy(modelMaintenanceBusy = false, modelInfo = modelManager.info(), statusMessage = message.first, statusIsError = message.second) }
            modelIdleUnloadJob = null
        }
    }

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
        executionPolicy.revokeRoutine(routine.name, routine.commands)
        store.deleteRoutine(routine.id)
        mutableState.update { it.copy(routines = store.routines(), statusMessage = "Routine deleted.", statusIsError = false) }
    }

    fun deleteConversation(conversation: Conversation) {
        if (state.value.generating) { stopGeneration(); return }
        if (state.value.processingMessage) { setStatus("Wait for message routing to finish before deleting a conversation.", false); return }
        mutableState.update { it.copy(confirmDeleteConversation = conversation) }
    }
    fun cancelDeleteConversation() { mutableState.update { it.copy(confirmDeleteConversation = null) } }
    fun confirmDeleteConversation() {
        if (state.value.generating) { stopGeneration(); return }
        if (state.value.processingMessage) { setStatus("Wait for message routing to finish before deleting a conversation.", false); return }
        if (!prepareForConversationSwitch()) return
        val conversation = state.value.confirmDeleteConversation ?: return
        store.deleteConversation(conversation.id)
        val next = store.listConversations().firstOrNull() ?: return
        mutableState.update { it.copy(confirmDeleteConversation = null, conversations = store.listConversations(), selectedConversationId = next.id, messages = store.messages(next.id), statusMessage = "Conversation and its messages deleted.", statusIsError = false) }
    }

    fun clearConversationHistory() {
        if (state.value.generating) { stopGeneration(); return }
        if (state.value.processingMessage) { setStatus("Wait for message routing to finish before clearing conversation history.", false); return }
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

    fun setExecutionMode(mode: ExecutionMode) {
        executionPolicy.setMode(mode)
        mutableState.update { it.copy(executionMode = mode, statusMessage = "${mode.title} saved on this device.", statusIsError = false) }
    }

    fun refreshApps() {
        viewModelScope.launch(Dispatchers.IO) {
            val apps = try { device.installedApps() } catch (_: Exception) { emptyList() }
            withContext(Dispatchers.Main) { mutableState.update { it.copy(installedApps = apps) } }
        }
    }

    fun setAppAliases(packageName: String, aliases: String) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val apps = device.setAppAliases(packageName, aliases)
                withContext(Dispatchers.Main) { mutableState.update { it.copy(installedApps = apps, statusMessage = "Application aliases saved locally.", statusIsError = false) } }
            } catch (error: Exception) {
                withContext(Dispatchers.Main) { setStatus(error.message ?: "Could not save application aliases.", true) }
            }
        }
    }

    fun setPreferredApp(query: String, packageName: String) {
        device.rememberAppChoice(query, packageName)
        setStatus("${query.replaceFirstChar { it.uppercase() }} preference saved for this installed app.", false)
    }

    fun offlineSpeechModelPath(): String? = voskModelStore.modelDirectory()?.absolutePath

    fun setSpeechModelInUse(sessionId: Long, inUse: Boolean) {
        if (inUse) {
            speechModelUseSessionId = sessionId
            mutableState.update { it.copy(speechModelInUse = true) }
        } else if (speechModelUseSessionId == sessionId) {
            speechModelUseSessionId = null
            mutableState.update { it.copy(speechModelInUse = false) }
        }
    }

    fun refreshOfflineSpeechModel() {
        val revision = speechModelStoreRevision
        viewModelScope.launch(Dispatchers.IO) {
            val info = try { voskModelStore.info() } catch (_: Exception) { null }
            withContext(Dispatchers.Main) {
                if (revision == speechModelStoreRevision && !state.value.importingSpeechModel && !state.value.deletingSpeechModel) {
                    mutableState.update { it.copy(offlineSpeechModel = info) }
                }
            }
        }
    }

    fun importOfflineSpeechModel(uri: Uri) {
        if (state.value.importingSpeechModel || state.value.deletingSpeechModel || state.value.speechModelInUse || state.value.importingModel || state.value.generating || state.value.processingMessage || state.value.benchmarking || state.value.actionBusy || state.value.modelMaintenanceBusy || state.value.actionPlan != null || state.value.fileOperationBusy) return
        speechModelStoreRevision++
        mutableState.update { it.copy(importingSpeechModel = true, speechModelImportBytes = 0, statusMessage = "Importing and checking the local Vosk model ZIP…", statusIsError = false) }
        val job = viewModelScope.launch(Dispatchers.IO) {
            val currentJob = coroutineContext[Job]
            var completedInfo: OfflineSpeechModelInfo? = null
            try {
                val info = voskModelStore.importZip(
                    uri,
                    ensureActive = { currentJob?.ensureActive() },
                    onProgress = { bytes -> mutableState.update { it.copy(speechModelImportBytes = bytes) } }
                )
                completedInfo = info
                withContext(Dispatchers.Main) {
                    speechModelStoreRevision++
                    mutableState.update { it.copy(
                        importingSpeechModel = false,
                        speechModelImportBytes = info.sizeBytes,
                        offlineSpeechModel = info,
                        statusMessage = "Imported ${info.name} (${formatBytes(info.sizeBytes)}). ZIP structure was validated; native Vosk compatibility is checked when recognition starts.",
                        statusIsError = false
                    ) }
                }
            } catch (cancelled: CancellationException) {
                val info = completedInfo ?: try { voskModelStore.info() } catch (_: Exception) { null }
                val message = if (completedInfo != null) {
                    "Vosk model import completed as cancellation was requested; the newly validated model is active."
                } else {
                    "Vosk model import cancelled before replacement. The previously imported model was kept."
                }
                withContext(NonCancellable + Dispatchers.Main) {
                    speechModelStoreRevision++
                    mutableState.update { it.copy(importingSpeechModel = false, offlineSpeechModel = info, statusMessage = message, statusIsError = false) }
                }
                throw cancelled
            } catch (error: Exception) {
                val info = try { voskModelStore.info() } catch (_: Exception) { null }
                withContext(Dispatchers.Main) {
                    speechModelStoreRevision++
                    mutableState.update { it.copy(importingSpeechModel = false, offlineSpeechModel = info, statusMessage = error.message ?: "Vosk model import failed.", statusIsError = true) }
                }
            } finally {
                if (speechModelImportJob === currentJob) speechModelImportJob = null
            }
        }
        speechModelImportJob = job
    }

    fun cancelOfflineSpeechModelImport() {
        speechModelImportJob?.cancel(CancellationException("Speech model import cancelled by the user."))
    }

    fun deleteOfflineSpeechModel() {
        val current = state.value
        if (current.importingSpeechModel || current.deletingSpeechModel || current.speechModelInUse || current.generating || current.processingMessage || current.importingModel || current.benchmarking || current.actionBusy || current.modelMaintenanceBusy || current.fileOperationBusy || current.actionPlan != null) return
        speechModelStoreRevision++
        mutableState.update { it.copy(deletingSpeechModel = true, statusMessage = "Removing the local Vosk model…", statusIsError = false) }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                check(voskModelStore.removeModel()) { "Android could not remove the local Vosk model." }
                withContext(Dispatchers.Main) {
                    speechModelStoreRevision++
                    mutableState.update { it.copy(deletingSpeechModel = false, offlineSpeechModel = null, statusMessage = "Local Vosk speech model removed. No audio or conversation history was changed.", statusIsError = false) }
                }
            } catch (error: Exception) {
                val info = try { voskModelStore.info() } catch (_: Exception) { null }
                withContext(Dispatchers.Main) {
                    speechModelStoreRevision++
                    mutableState.update { it.copy(deletingSpeechModel = false, offlineSpeechModel = info, statusMessage = error.message ?: "Could not remove the local Vosk model.", statusIsError = true) }
                }
            }
        }
    }

    fun setRoutineTrusted(routine: StoredRoutine, trusted: Boolean) {
        val decision = if (trusted) executionPolicy.authorizeRoutine(routine.name, routine.commands).also {
            if (!it.automatic) executionPolicy.revokeRoutine(routine.name, routine.commands)
        } else {
            executionPolicy.revokeRoutine(routine.name, routine.commands)
            com.seedzero.ai.commands.PolicyDecision(true, "Automatic authorization removed for ${routine.name}.")
        }
        mutableState.update { it.copy(
            routines = store.routines().map { item -> item.copy(trusted = executionPolicy.isRoutineAuthorized(item.name, item.commands)) },
            statusMessage = decision.reason,
            statusIsError = !decision.automatic
        ) }
    }

    fun authorizeFolder(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                fileAgent.authorizeTree(uri)
                val folders = fileAgent.authorizedFolders()
                withContext(Dispatchers.Main) { mutableState.update { it.copy(authorizedFolders = folders, statusMessage = "Folder access saved. NOVA will search only these selected locations.", statusIsError = false) } }
            } catch (error: Exception) {
                withContext(Dispatchers.Main) { setStatus(error.message ?: "Could not authorize this folder.", true) }
            }
        }
    }

    fun revokeFolder(folder: AuthorizedFolder) {
        if (state.value.fileOperationBusy) return
        viewModelScope.launch(Dispatchers.IO) {
            fileAgent.revoke(folder.uri)
            val folders = fileAgent.authorizedFolders()
            withContext(Dispatchers.Main) {
                mutableState.update {
                    it.copy(
                        authorizedFolders = folders,
                        fileResults = it.fileResults.filterNot { result -> result.rootUri == folder.uri },
                        duplicateFileGroups = emptyList(),
                        duplicateSearchComplete = false,
                        selectedFileUris = emptySet(),
                        filePreview = null,
                        statusMessage = "Folder access revoked. Refresh the search to inspect remaining authorized folders.",
                        statusIsError = false
                    )
                }
            }
        }
    }

    fun searchFiles(query: String, searchContents: Boolean = false) {
        val clean = query.trim().take(160)
        if (clean.isBlank() || state.value.fileOperationBusy) return
        mutableState.update {
            it.copy(
                fileOperationBusy = true,
                fileOperationProgress = null,
                duplicateFileGroups = emptyList(),
                duplicateSearchComplete = false,
                fileQuery = clean,
                fileSearchContents = searchContents,
                fileResults = emptyList(),
                selectedFileUris = emptySet(),
                statusMessage = if (searchContents) "Searching authorized text-file contents locally…" else "Searching authorized folders…",
                statusIsError = false
            )
        }
        launchFileOperation {
            val operationJob = coroutineContext[Job]
            try {
                if (searchContents) {
                    val result = fileAgent.searchContents(
                        query = clean,
                        ensureActive = { operationJob?.ensureActive() },
                        onProgress = { progress ->
                            mutableState.update {
                                it.copy(
                                    fileOperationProgress = FileOperationProgress(
                                        progress.completedFiles,
                                        progress.totalFiles,
                                        progress.currentFileName,
                                        progress.bytesRead,
                                        progress.expectedBytes,
                                        "Searching contents"
                                    )
                                )
                            }
                        }
                    )
                    val summary = "Found ${result.files.size} file(s) containing the query after reading ${formatBytes(result.bytesRead)} across ${result.filesSearched} of ${result.filesConsidered} eligible text file(s). Skipped ${result.filesSkipped}; scanned ${result.entriesScanned} entries. Local search is limited to ${formatBytes(FileAgent.MAX_CONTENT_SEARCH_FILE_BYTES)} per file and ${formatBytes(FileAgent.MAX_CONTENT_SEARCH_BATCH_BYTES)} total."
                    withContext(NonCancellable + Dispatchers.Main) {
                        mutableState.update { it.copy(fileOperationBusy = false, fileOperationProgress = null, fileResults = result.files, statusMessage = summary, statusIsError = false) }
                    }
                } else {
                    val result = fileAgent.search(clean) { operationJob?.ensureActive() }
                    withContext(NonCancellable + Dispatchers.Main) {
                        mutableState.update { it.copy(fileOperationBusy = false, fileOperationProgress = null, fileResults = result.files, statusMessage = "Found ${result.files.size} matches across ${result.foldersScanned} authorized folders (scanned ${result.filesScanned} entries).", statusIsError = false) }
                    }
                }
            } catch (cancelled: CancellationException) {
                withContext(NonCancellable + Dispatchers.Main) { mutableState.update { it.copy(fileOperationBusy = false, fileOperationProgress = null, statusMessage = "File search cancelled.", statusIsError = false) } }
                throw cancelled
            } catch (error: Exception) {
                withContext(Dispatchers.Main) { mutableState.update { it.copy(fileOperationBusy = false, fileOperationProgress = null, statusMessage = error.message ?: "File search failed.", statusIsError = true) } }
            }
        }
    }

    private fun refreshCurrentFileResults(ensureActive: () -> Unit = {}): List<ManagedFile> {
        val current = state.value
        if (current.fileQuery.isBlank()) return emptyList()
        return if (current.fileSearchContents) {
            fileAgent.searchContents(current.fileQuery, ensureActive).files
        } else {
            fileAgent.search(current.fileQuery, ensureActive).files
        }
    }

    fun findDuplicateFiles() {
        if (state.value.fileOperationBusy) return
        mutableState.update {
            it.copy(
                fileOperationBusy = true,
                fileOperationProgress = null,
                duplicateFileGroups = emptyList(),
                duplicateSearchComplete = false,
                statusMessage = "Hashing eligible files in authorized folders…",
                statusIsError = false
            )
        }
        launchFileOperation {
            val operationJob = coroutineContext[Job]
            val scan = fileAgent.findDuplicates(
                ensureActive = { operationJob?.ensureActive() },
                onProgress = { progress ->
                    mutableState.update {
                        it.copy(
                            fileOperationProgress = FileOperationProgress(
                                progress.completedFiles,
                                progress.totalFiles,
                                progress.currentFileName,
                                progress.bytesHashed,
                                progress.expectedBytes,
                                "Hashing"
                            )
                        )
                    }
                }
            )
            val groups = scan.groups
                .sortedBy { it.files.firstOrNull()?.name.orEmpty().lowercase(Locale.ROOT) }
            val results = groups.flatMap { it.files }.distinctBy { it.uri }
            withContext(NonCancellable + Dispatchers.Main) {
                mutableState.update {
                    it.copy(
                        fileOperationBusy = false,
                        fileOperationProgress = null,
                        fileQuery = "all files",
                        fileSearchContents = false,
                        fileResults = results,
                        duplicateFileGroups = groups,
                        duplicateSearchComplete = true,
                        selectedFileUris = emptySet(),
                        statusMessage = "Found ${groups.size} potential duplicate group(s). Fully hashed ${scan.filesHashed} of ${scan.filesConsidered} returned files (${formatBytes(scan.bytesHashed)} processed); skipped ${scan.filesSkipped}. Each file is limited to ${formatBytes(FileAgent.MAX_HASH_BYTES)} and the total hash budget is ${formatBytes(FileAgent.MAX_HASH_BATCH_BYTES)} across at most ${FileAgent.MAX_RESULTS} returned files (${scan.entriesScanned} entries scanned). Review each group before deleting.",
                        statusIsError = false
                    )
                }
            }
        }
    }

    fun createFileFolder(name: String, targetRootUri: String? = null) {
        if (state.value.fileOperationBusy) return
        mutableState.update { it.copy(fileOperationBusy = true, fileOperationProgress = null, duplicateFileGroups = emptyList(), duplicateSearchComplete = false) }
        launchFileOperation {
            val operationJob = coroutineContext[Job]
            operationJob?.ensureActive()
            val result = fileAgent.createFolder(name, targetRootUri)
            withContext(NonCancellable + Dispatchers.Main) { mutableState.update { it.copy(fileOperationBusy = false, statusMessage = result.message, statusIsError = result !is com.seedzero.ai.commands.DeviceResult.Success) } }
        }
    }

    fun toggleFileSelection(file: ManagedFile) {
        mutableState.update { current -> current.copy(selectedFileUris = if (file.uri in current.selectedFileUris) current.selectedFileUris - file.uri else current.selectedFileUris + file.uri) }
    }

    fun clearFileSelection() { mutableState.update { it.copy(selectedFileUris = emptySet()) } }

    fun cancelFileOperation() {
        fileOperationJob?.cancel(CancellationException("File operation cancelled by the user."))
    }

    private fun launchFileOperation(block: suspend () -> Unit) {
        val job = viewModelScope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
            val currentJob = coroutineContext[Job]
            try {
                currentJob?.ensureActive()
                block()
            } catch (cancelled: CancellationException) {
                withContext(NonCancellable + Dispatchers.Main) {
                    mutableState.update { current ->
                        if (current.fileOperationBusy || current.fileOperationProgress != null) current.copy(fileOperationBusy = false, fileOperationProgress = null, statusMessage = "File operation cancelled.", statusIsError = false) else current
                    }
                }
                throw cancelled
            } catch (error: Exception) {
                withContext(NonCancellable + Dispatchers.Main) {
                    mutableState.update { it.copy(fileOperationBusy = false, fileOperationProgress = null, statusMessage = error.message ?: "File operation failed.", statusIsError = true) }
                }
            } finally {
                withContext(NonCancellable + Dispatchers.Main) {
                    mutableState.update {
                        if (it.fileOperationBusy || it.fileOperationProgress != null) it.copy(fileOperationBusy = false, fileOperationProgress = null) else it
                    }
                }
                if (fileOperationJob === currentJob) fileOperationJob = null
            }
        }
        fileOperationJob = job
        job.start()
    }

    fun deleteSelectedFiles() {
        val selected = state.value.selectedFileUris.toList()
        if (selected.isEmpty() || state.value.fileOperationBusy) return
        mutableState.update { it.copy(fileOperationBusy = true, fileOperationProgress = null, duplicateFileGroups = emptyList(), duplicateSearchComplete = false, statusMessage = "Deleting selected files…", statusIsError = false) }
        launchFileOperation {
            val operationJob = coroutineContext[Job]
            val results = ArrayList<com.seedzero.ai.commands.DeviceResult>()
            try {
                selected.forEach { uri -> operationJob?.ensureActive(); results += fileAgent.deleteSelected(uri) }
                val succeeded = results.count { it is com.seedzero.ai.commands.DeviceResult.Success }
                val errors = results.filterNot { it is com.seedzero.ai.commands.DeviceResult.Success }.joinToString(" ") { it.message }
                val refreshed = refreshCurrentFileResults { operationJob?.ensureActive() }
                withContext(NonCancellable + Dispatchers.Main) {
                    mutableState.update { it.copy(
                        fileOperationBusy = false,
                        fileResults = refreshed,
                        selectedFileUris = emptySet(),
                        statusMessage = "Deleted $succeeded of ${selected.size} selected file(s). $errors".trim(),
                        statusIsError = succeeded != selected.size
                    ) }
                }
            } catch (cancelled: CancellationException) {
                val succeeded = results.count { it is com.seedzero.ai.commands.DeviceResult.Success }
                val refreshed = try { refreshCurrentFileResults() } catch (_: Exception) { emptyList() }
                withContext(NonCancellable + Dispatchers.Main) {
                    mutableState.update { it.copy(
                        fileOperationBusy = false,
                        fileResults = refreshed,
                        selectedFileUris = emptySet(),
                        statusMessage = "Cancelled after deleting $succeeded of ${selected.size} selected file(s). Completed deletions cannot be undone.",
                        statusIsError = succeeded > 0
                    ) }
                }
                throw cancelled
            } catch (error: Exception) {
                val succeeded = results.count { it is com.seedzero.ai.commands.DeviceResult.Success }
                withContext(Dispatchers.Main) {
                    mutableState.update { it.copy(
                        fileOperationBusy = false,
                        selectedFileUris = emptySet(),
                        statusMessage = "Delete operation stopped after deleting $succeeded of ${selected.size} file(s): ${error.message ?: "unknown error"}",
                        statusIsError = true
                    ) }
                }
            }
        }
    }

    fun copySelectedFiles(destinationRootUri: String, move: Boolean = false) {
        val selected = state.value.selectedFileUris.toList()
        if (selected.isEmpty() || state.value.fileOperationBusy) return
        mutableState.update {
            it.copy(
                fileOperationBusy = true,
                duplicateFileGroups = emptyList(),
                duplicateSearchComplete = false,
                fileOperationProgress = FileOperationProgress(0, selected.size, "Preparing files", 0L, null, if (move) "Moving" else "Copying"),
                statusMessage = if (move) "Moving selected files…" else "Copying selected files…",
                statusIsError = false
            )
        }
        launchFileOperation {
            val operationJob = coroutineContext[Job]
            val results = ArrayList<com.seedzero.ai.commands.DeviceResult>()
            val metadataByUri = state.value.fileResults.associateBy { it.uri }
            var batchBytesRemaining = FileAgent.MAX_COPY_BATCH_BYTES
            try {
                val preflight = fileAgent.preflightCopy(selected, destinationRootUri) { operationJob?.ensureActive() }
                if (!preflight.canProceed) {
                    withContext(NonCancellable + Dispatchers.Main) {
                        mutableState.update {
                            it.copy(
                                fileOperationBusy = false,
                                fileOperationProgress = null,
                                statusMessage = "${if (move) "Move" else "Copy"} preflight stopped before any files were written: ${preflight.issues.joinToString(" ")}",
                                statusIsError = true
                            )
                        }
                    }
                    return@launchFileOperation
                }
                val unknownSizeNote = if (preflight.unknownSizeFiles > 0) " ${preflight.unknownSizeFiles} file(s) have unknown size; the streaming limits still apply." else ""
                mutableState.update {
                    it.copy(
                        fileOperationProgress = FileOperationProgress(0, selected.size, "Preflight complete", 0L, null, if (move) "Moving" else "Copying"),
                        statusMessage = "Preflight passed for ${preflight.fileCount} file(s), with ${formatBytes(preflight.knownBytes)} in reported sizes.$unknownSizeNote SAF does not expose a reliable generic free-space estimate; provider storage errors can still stop the transfer."
                    )
                }
                for ((index, uri) in selected.withIndex()) {
                    operationJob?.ensureActive()
                    if (batchBytesRemaining <= 0L) {
                        results += com.seedzero.ai.commands.DeviceResult.Failure(
                            "NOVA's ${formatBytes(FileAgent.MAX_COPY_BATCH_BYTES)} total copy/move limit was reached; ${selected.size - index} remaining file(s) were not processed."
                        )
                        break
                    }
                    val metadata = metadataByUri[uri]
                    val currentName = metadata?.name ?: "Selected file ${index + 1}"
                    val expectedBytes = metadata?.sizeBytes?.takeIf { it > 0L }
                    mutableState.update {
                        it.copy(fileOperationProgress = FileOperationProgress(index, selected.size, currentName, 0L, expectedBytes, if (move) "Moving" else "Copying"))
                    }
                    val result = fileAgent.copyInto(
                        sourceUri = uri,
                        destinationRootUri = destinationRootUri,
                        move = move,
                        maxBytes = batchBytesRemaining,
                        onProgress = { copied ->
                            mutableState.update {
                                it.copy(fileOperationProgress = FileOperationProgress(index, selected.size, currentName, copied, expectedBytes, if (move) "Moving" else "Copying"))
                            }
                        },
                        ensureActive = { operationJob?.ensureActive() }
                    )
                    val bytesAttempted = when (result) {
                        is com.seedzero.ai.commands.DeviceResult.Success -> result.bytesTransferred ?: 0L
                        is com.seedzero.ai.commands.DeviceResult.Failure -> result.bytesAttempted
                        else -> 0L
                    }
                    batchBytesRemaining = (batchBytesRemaining - bytesAttempted).coerceAtLeast(0L)
                    results += result
                    mutableState.update {
                        it.copy(fileOperationProgress = FileOperationProgress(index + 1, selected.size, currentName, bytesAttempted, expectedBytes, if (move) "Moving" else "Copying"))
                    }
                }
                val succeeded = results.count { it is com.seedzero.ai.commands.DeviceResult.Success }
                val errors = results.filterNot { it is com.seedzero.ai.commands.DeviceResult.Success }.joinToString(" ") { it.message }
                val refreshed = refreshCurrentFileResults { operationJob?.ensureActive() }
                withContext(NonCancellable + Dispatchers.Main) {
                    mutableState.update { it.copy(
                        fileOperationBusy = false,
                        fileOperationProgress = null,
                        fileResults = refreshed,
                        duplicateFileGroups = emptyList(),
                        selectedFileUris = emptySet(),
                        statusMessage = "${if (move) "Moved" else "Copied"} $succeeded of ${selected.size} selected file(s). $errors".trim(),
                        statusIsError = succeeded != selected.size
                    ) }
                }
            } catch (cancelled: CancellationException) {
                val succeeded = results.count { it is com.seedzero.ai.commands.DeviceResult.Success }
                val errors = results.filterNot { it is com.seedzero.ai.commands.DeviceResult.Success }.joinToString(" ") { it.message }
                val refreshed = try { refreshCurrentFileResults() } catch (_: Exception) { emptyList() }
                withContext(NonCancellable + Dispatchers.Main) {
                    mutableState.update { it.copy(
                        fileOperationBusy = false,
                        fileOperationProgress = null,
                        fileResults = refreshed,
                        duplicateFileGroups = emptyList(),
                        selectedFileUris = emptySet(),
                        statusMessage = "Cancelled after ${if (move) "moving" else "copying"} $succeeded of ${selected.size} file(s). Completed operations remain; an in-progress file was rolled back where possible. $errors".trim(),
                        statusIsError = succeeded > 0 || errors.isNotBlank()
                    ) }
                }
                throw cancelled
            } catch (error: Exception) {
                val succeeded = results.count { it is com.seedzero.ai.commands.DeviceResult.Success }
                withContext(Dispatchers.Main) {
                    mutableState.update { it.copy(
                        fileOperationBusy = false,
                        fileOperationProgress = null,
                        statusMessage = "${if (move) "Move" else "Copy"} stopped after completing $succeeded of ${selected.size} file(s): ${error.message ?: "unknown error"}",
                        statusIsError = true
                    ) }
                }
            }
        }
    }

    fun renameFile(uri: String, newName: String) {
        if (state.value.fileOperationBusy) return
        mutableState.update { it.copy(fileOperationBusy = true, fileOperationProgress = null, duplicateFileGroups = emptyList(), duplicateSearchComplete = false) }
        launchFileOperation {
            val operationJob = coroutineContext[Job]
            operationJob?.ensureActive()
            val result = fileAgent.rename(uri, newName)
            val refreshed = try {
                operationJob?.ensureActive()
                refreshCurrentFileResults { operationJob?.ensureActive() }
            } catch (cancelled: CancellationException) {
                val completed = result is com.seedzero.ai.commands.DeviceResult.Success
                withContext(NonCancellable + Dispatchers.Main) {
                    mutableState.update { it.copy(
                        fileOperationBusy = false,
                        selectedFileUris = emptySet(),
                        statusMessage = if (completed) "${result.message} The rename completed; refreshing the search results was cancelled." else "${result.message} Refreshing the search results was cancelled.",
                        statusIsError = !completed
                    ) }
                }
                throw cancelled
            } catch (_: Exception) { emptyList() }
            withContext(NonCancellable + Dispatchers.Main) {
                mutableState.update { it.copy(
                    fileOperationBusy = false,
                    fileResults = refreshed,
                    selectedFileUris = emptySet(),
                    statusMessage = result.message,
                    statusIsError = result !is com.seedzero.ai.commands.DeviceResult.Success
                ) }
            }
        }
    }

    fun createZipFromSelection(destinationRootUri: String, archiveName: String) {
        val selected = state.value.selectedFileUris.toList()
        if (selected.isEmpty() || state.value.fileOperationBusy) return
        mutableState.update { it.copy(fileOperationBusy = true, fileOperationProgress = null, duplicateFileGroups = emptyList(), duplicateSearchComplete = false, statusMessage = "Creating ZIP archive…", statusIsError = false) }
        launchFileOperation {
            val operationJob = coroutineContext[Job]
            try {
                val result = fileAgent.createZip(selected, destinationRootUri, archiveName) { operationJob?.ensureActive() }
                withContext(NonCancellable + Dispatchers.Main) {
                    mutableState.update { it.copy(fileOperationBusy = false, selectedFileUris = emptySet(), statusMessage = result.message, statusIsError = result !is com.seedzero.ai.commands.DeviceResult.Success) }
                }
            } catch (cancelled: CancellationException) {
                withContext(NonCancellable + Dispatchers.Main) { mutableState.update { it.copy(fileOperationBusy = false, statusMessage = "ZIP creation cancelled. The partial archive was removed where possible.", statusIsError = false) } }
                throw cancelled
            } catch (error: Exception) {
                withContext(Dispatchers.Main) { mutableState.update { it.copy(fileOperationBusy = false, statusMessage = error.message ?: "ZIP creation failed.", statusIsError = true) } }
            }
        }
    }

    fun extractSelectedZip(destinationRootUri: String) {
        val selected = state.value.selectedFileUris.singleOrNull() ?: return
        if (state.value.fileOperationBusy) return
        mutableState.update { it.copy(fileOperationBusy = true, fileOperationProgress = null, duplicateFileGroups = emptyList(), duplicateSearchComplete = false, statusMessage = "Extracting ZIP safely…", statusIsError = false) }
        launchFileOperation {
            val operationJob = coroutineContext[Job]
            var completedResult: com.seedzero.ai.commands.DeviceResult? = null
            try {
                val result = fileAgent.extractZip(selected, destinationRootUri) { operationJob?.ensureActive() }
                completedResult = result
                val refreshed = refreshCurrentFileResults { operationJob?.ensureActive() }
                withContext(NonCancellable + Dispatchers.Main) {
                    mutableState.update { it.copy(fileOperationBusy = false, fileResults = refreshed, selectedFileUris = emptySet(), statusMessage = result.message, statusIsError = result !is com.seedzero.ai.commands.DeviceResult.Success) }
                }
            } catch (cancelled: CancellationException) {
                val refreshed = try { refreshCurrentFileResults() } catch (_: Exception) { emptyList() }
                val message = when (val result = completedResult) {
                    is com.seedzero.ai.commands.DeviceResult.Success -> "${result.message} Search-results refresh was cancelled; search again to update the list."
                    is com.seedzero.ai.commands.DeviceResult.Failure -> result.message
                    else -> "ZIP extraction cancelled. Newly created entries were removed where the document provider allowed it."
                }
                withContext(NonCancellable + Dispatchers.Main) {
                    mutableState.update { it.copy(
                        fileOperationBusy = false,
                        fileResults = refreshed,
                        selectedFileUris = emptySet(),
                        statusMessage = message,
                        statusIsError = completedResult is com.seedzero.ai.commands.DeviceResult.Failure
                    ) }
                }
                throw cancelled
            } catch (error: Exception) {
                withContext(NonCancellable + Dispatchers.Main) { mutableState.update { it.copy(fileOperationBusy = false, statusMessage = error.message ?: "ZIP extraction failed.", statusIsError = true) } }
            }
        }
    }

    fun readFilePreview(file: ManagedFile) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val text = fileAgent.readText(file.uri)
                withContext(Dispatchers.Main) { mutableState.update { it.copy(filePreview = file.name to text, statusMessage = "Opened a local text file. Its contents were not sent to the model.", statusIsError = false) } }
            } catch (error: Exception) {
                withContext(Dispatchers.Main) { setStatus(error.message ?: "Could not read this file.", true) }
            }
        }
    }

    fun closeFilePreview() { mutableState.update { it.copy(filePreview = null) } }

    fun refreshAuthorizedFolders() {
        viewModelScope.launch(Dispatchers.IO) {
            val folders = try { fileAgent.authorizedFolders() } catch (_: Exception) { emptyList() }
            withContext(Dispatchers.Main) { mutableState.update { it.copy(authorizedFolders = folders) } }
        }
    }

    fun refreshModel() { mutableState.update { it.copy(modelInfo = modelManager.info()) } }
    private fun refreshChat() {
        val id = state.value.selectedConversationId
        if (id > 0) mutableState.update { it.copy(messages = store.messages(id), conversations = store.listConversations()) }
    }
    private fun refreshConversations() { mutableState.update { it.copy(conversations = store.listConversations()) } }
    private fun refreshMemories() { mutableState.update { it.copy(memories = store.memories(), personalFacts = try { personalFactStore.latestFacts() } catch (_: Exception) { it.personalFacts }) } }
    private fun refreshDocuments() { mutableState.update { it.copy(documents = store.documents()) } }
    private fun refreshRoutines() { mutableState.update { it.copy(routines = store.routines().map { routine -> routine.copy(trusted = executionPolicy.isRoutineAuthorized(routine.name, routine.commands)) }) } }
    private fun refreshHistory() { mutableState.update { it.copy(conversations = store.listConversations(), actionHistory = store.actionHistory()) } }
    private fun refreshAll() {
        val conversationId = store.ensureConversation()
        mutableState.update { it.copy(
            selectedConversationId = conversationId,
            conversations = store.listConversations(),
            messages = store.messages(conversationId),
            modelInfo = modelManager.info(),
            memories = store.memories(),
            personalFacts = try { personalFactStore.latestFacts() } catch (_: Exception) { emptyList() },
            documents = store.documents(),
            routines = store.routines().map { routine -> routine.copy(trusted = executionPolicy.isRoutineAuthorized(routine.name, routine.commands)) },
            authorizedFolders = fileAgent.authorizedFolders(),
            actionHistory = store.actionHistory(),
            deviceSnapshot = device.snapshot()
        ) }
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

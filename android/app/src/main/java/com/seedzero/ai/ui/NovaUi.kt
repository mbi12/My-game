package com.seedzero.ai.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.seedzero.ai.AppScreen
import com.seedzero.ai.MainUiState
import com.seedzero.ai.MainViewModel
import com.seedzero.ai.ai.ModelInfo
import com.seedzero.ai.commands.DeviceSnapshot
import com.seedzero.ai.commands.ExecutionMode
import com.seedzero.ai.commands.AppResolver
import com.seedzero.ai.commands.ManagedFile
import com.seedzero.ai.data.AppSettings
import com.seedzero.ai.data.ChatMessage
import com.seedzero.ai.data.Conversation
import com.seedzero.ai.data.MemoryRecord
import com.seedzero.ai.data.StoredDocument
import com.seedzero.ai.data.StoredRoutine
import java.text.DateFormat
import java.util.Date
import java.util.Locale

private val Ink = Color(0xFF080D13)
private val Panel = Color(0xFF111A24)
private val PanelRaised = Color(0xFF172431)
private val Mint = Color(0xFF65E6BD)
private val Sky = Color(0xFF8BC9FF)
private val Muted = Color(0xFF99AAB9)
private val Hairline = Color(0xFF293746)
private val Danger = Color(0xFFFF8B8B)

@Composable
fun NovaTheme(content: @Composable () -> Unit) {
    val colors = darkColorScheme(
        primary = Mint,
        onPrimary = Ink,
        primaryContainer = Color(0xFF15382F),
        onPrimaryContainer = Color(0xFFBCF5E1),
        secondary = Sky,
        onSecondary = Ink,
        background = Ink,
        onBackground = Color(0xFFE9F0F5),
        surface = Panel,
        onSurface = Color(0xFFE9F0F5),
        surfaceVariant = PanelRaised,
        onSurfaceVariant = Muted,
        outline = Hairline,
        error = Danger,
        onError = Ink
    )
    MaterialTheme(colorScheme = colors, typography = MaterialTheme.typography, content = content)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NovaApp(
    viewModel: MainViewModel,
    onPickModel: () -> Unit,
    onPickDocument: () -> Unit,
    onPickFolder: () -> Unit,
    onPickLegacy: () -> Unit,
    onPickSpeechModel: () -> Unit,
    onRequestDevicePermission: (String) -> Unit,
    speechText: String,
    speechStatus: String,
    speechListening: Boolean,
    onToggleSpeech: () -> Unit,
    onStartSpeechHold: () -> Unit,
    onStopSpeechHold: () -> Unit,
    onCancelSpeech: () -> Unit,
    onConsumeSpeech: () -> Unit,
    onSpeak: (String) -> Unit,
    onStopSpeaking: () -> Unit,
    speechOutputAvailable: Boolean
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(state.actionPermission, state.actionConfirmationRequired) {
        val permission = state.actionPermission
        if (permission != null && !state.actionConfirmationRequired) onRequestDevicePermission(permission)
    }
    LaunchedEffect(state.screen, state.settings.speechEnabled) {
        if (state.screen != AppScreen.CHAT || !state.settings.speechEnabled) onCancelSpeech()
    }
    var menuExpanded by remember { mutableStateOf(false) }
    var confirmDeleteModel by remember { mutableStateOf(false) }
    var clearHistoryConfirm by remember { mutableStateOf(false) }
    var editingConversation by remember { mutableStateOf<Conversation?>(null) }
    var editTitle by rememberSaveable { mutableStateOf("") }

    NovaTheme {
        Scaffold(
            modifier = Modifier.fillMaxSize().imePadding(),
            contentWindowInsets = WindowInsets.statusBars,
            topBar = {
                CenterAlignedTopAppBar(
                    title = {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                NovaMark(Modifier.size(22.dp))
                                Text("NOVA", fontWeight = FontWeight.ExtraBold, letterSpacing = 2.sp, fontSize = 18.sp)
                            }
                            Text("SEED ZERO  ·  ON DEVICE", color = Muted, fontSize = 9.sp, letterSpacing = 1.3.sp)
                        }
                    },
                    navigationIcon = {
                        Box {
                            IconButton(onClick = { menuExpanded = true }) { Icon(Icons.Default.Menu, contentDescription = "Open navigation") }
                            DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                                listOf(
                                    AppScreen.CHAT to "Chat",
                                    AppScreen.HISTORY to "Conversation history",
                                    AppScreen.MEMORY to "Memories",
                                    AppScreen.DOCUMENTS to "Documents",
                                    AppScreen.FILES to "Files",
                                    AppScreen.ROUTINES to "Routines",
                                    AppScreen.DEVICE to "Device status",
                                    AppScreen.MODELS to "Models",
                                    AppScreen.SETTINGS to "Settings"
                                ).forEach { (screen, label) ->
                                    DropdownMenuItem(text = { Text(label) }, onClick = { menuExpanded = false; viewModel.navigate(screen) })
                                }
                            }
                        }
                    },
                    actions = {
                        IconButton(onClick = { viewModel.newConversation() }, enabled = !state.generating && !state.actionBusy) {
                            Icon(Icons.Default.Add, contentDescription = "New conversation", tint = Mint)
                        }
                    },
                    colors = TopAppBarDefaults.centerAlignedTopAppBarColors(containerColor = Ink, titleContentColor = Color.White)
                )
            },
            bottomBar = {
                NavigationBar(containerColor = Panel, windowInsets = WindowInsets.navigationBars) {
                    val mainScreens = listOf(
                        Triple(AppScreen.CHAT, "Chat", Icons.Default.Home),
                        Triple(AppScreen.MEMORY, "Memory", Icons.Default.Favorite),
                        Triple(AppScreen.DEVICE, "Device", Icons.Default.Info),
                        Triple(AppScreen.MODELS, "Models", Icons.Default.Settings)
                    )
                    mainScreens.forEach { (screen, label, icon) ->
                        NavigationBarItem(
                            selected = state.screen == screen,
                            onClick = { viewModel.navigate(screen) },
                            icon = { Icon(icon, contentDescription = null) },
                            label = { Text(label) },
                            colors = androidx.compose.material3.NavigationBarItemDefaults.colors(
                                selectedIconColor = Mint,
                                selectedTextColor = Mint,
                                indicatorColor = Color(0xFF19362F),
                                unselectedIconColor = Muted,
                                unselectedTextColor = Muted
                            )
                        )
                    }
                }
            },
            containerColor = Ink
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding)) {
                if (state.statusMessage.isNotBlank() && state.screen != AppScreen.CHAT) {
                    StatusBanner(state.statusMessage, state.statusIsError, Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                }
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    when (state.screen) {
                        AppScreen.CHAT -> ChatScreen(
                            state = state,
                            onSend = viewModel::submitMessage,
                            onStop = viewModel::stopGeneration,
                            onConfirmAction = viewModel::confirmDeviceAction,
                            onCancelAction = viewModel::cancelDeviceAction,
                            onPermission = onRequestDevicePermission,
                            onOpenSettings = viewModel::openActionSettings,
                            onChooseApp = viewModel::chooseActionApp,
                            onFeedback = viewModel::setFeedback,
                            onAttach = onPickDocument,
                            onToggleSpeech = onToggleSpeech,
                            onCancelSpeech = onCancelSpeech,
                            speechText = speechText,
                            speechStatus = speechStatus,
                            speechListening = speechListening,
                            onStartSpeechHold = onStartSpeechHold,
                            onStopSpeechHold = onStopSpeechHold,
                            onConsumeSpeech = onConsumeSpeech,
                            onSpeak = onSpeak,
                            onStopSpeaking = onStopSpeaking,
                            speechOutputAvailable = speechOutputAvailable
                        )
                        AppScreen.HISTORY -> HistoryScreen(
                            state = state,
                            onSearch = viewModel::setSearchText,
                            onSelect = { viewModel.selectConversation(it) },
                            onDelete = viewModel::deleteConversation,
                            onRename = { conversation -> editingConversation = conversation; editTitle = conversation.title },
                            onClearHistory = { clearHistoryConfirm = true }
                        )
                        AppScreen.MEMORY -> MemoryScreen(state, viewModel)
                        AppScreen.DOCUMENTS -> DocumentScreen(state, viewModel, onPickDocument, onPickLegacy)
                        AppScreen.FILES -> FileScreen(state, viewModel, onPickFolder)
                        AppScreen.ROUTINES -> RoutineScreen(state, viewModel)
                        AppScreen.DEVICE -> DeviceScreen(state, viewModel)
                        AppScreen.MODELS -> ModelScreen(state, viewModel, onPickModel, onDelete = { confirmDeleteModel = true })
                        AppScreen.SETTINGS -> SettingsScreen(state, viewModel, onPickSpeechModel)
                    }
                }
            }
        }

        state.memoryConfirmation?.let { content ->
            AlertDialog(
                onDismissRequest = viewModel::cancelRemember,
                title = { Text("Save this memory?") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                        Text("NOVA will keep this text in local storage and may use it in future answers when relevant.", color = Muted)
                        Text("“$content”", fontWeight = FontWeight.Medium)
                        Text("It stays on this device. Nothing is saved until you confirm.", fontSize = 12.sp, color = Muted)
                    }
                },
                confirmButton = { Button(onClick = viewModel::confirmRemember) { Text("Save on device") } },
                dismissButton = { TextButton(onClick = viewModel::cancelRemember) { Text("Cancel") } },
                containerColor = PanelRaised
            )
        }
        if (state.forgetAllConfirmation) {
            AlertDialog(
                onDismissRequest = viewModel::cancelForgetAll,
                title = { Text("Delete every saved memory?") },
                text = { Text("This removes saved memories and every structured personal fact, including their history. Conversations and imported documents will remain.", color = Muted) },
                confirmButton = { Button(onClick = viewModel::confirmForgetAll, colors = ButtonDefaults.buttonColors(containerColor = Danger)) { Text("Delete memories") } },
                dismissButton = { TextButton(onClick = viewModel::cancelForgetAll) { Text("Keep them") } },
                containerColor = PanelRaised
            )
        }
        state.confirmDeleteMemory?.let { memory ->
            ConfirmDeleteDialog("Delete this memory?", memory.content, onConfirm = viewModel::confirmDeleteMemory, onDismiss = viewModel::cancelDeleteMemory)
        }
        state.confirmDeleteDocument?.let { document ->
            ConfirmDeleteDialog("Delete imported document?", document.title, onConfirm = viewModel::confirmDeleteDocument, onDismiss = viewModel::cancelDeleteDocument)
        }
        state.confirmDeleteConversation?.let { conversation ->
            ConfirmDeleteDialog("Delete this conversation?", "${conversation.title}\nIts saved messages will also be deleted.", onConfirm = viewModel::confirmDeleteConversation, onDismiss = viewModel::cancelDeleteConversation)
        }
        state.legacyPreview?.let { plan ->
            AlertDialog(
                onDismissRequest = viewModel::cancelLegacyImport,
                title = { Text("Import Seed Zero backup?") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        Text("Version ${plan.sourceVersion} · ${plan.positiveExamples} learned examples · ${plan.rejectedExamples} corrections · ${plan.facts.size} facts · ${plan.documents.size} documents")
                        Text("The old neural weights are not compatible and will not be loaded. Safe text will be converted to searchable on-device memories and documents. Existing NOVA data will be kept.", color = Muted)
                        Text("The import is local and atomic. Review the counts, then confirm.", fontSize = 12.sp, color = Sky)
                    }
                },
                confirmButton = { Button(onClick = viewModel::confirmLegacyImport) { Text("Import locally") } },
                dismissButton = { TextButton(onClick = viewModel::cancelLegacyImport) { Text("Cancel") } },
                containerColor = PanelRaised
            )
        }
        if (confirmDeleteModel) {
            AlertDialog(
                onDismissRequest = { confirmDeleteModel = false },
                title = { Text("Delete stored model?") },
                text = { Text("This permanently removes the imported GGUF file from NOVA's private storage. Conversations and memories are not deleted.", color = Muted) },
                confirmButton = { Button(onClick = { confirmDeleteModel = false; viewModel.deleteModel() }, colors = ButtonDefaults.buttonColors(containerColor = Danger)) { Text("Delete model") } },
                dismissButton = { TextButton(onClick = { confirmDeleteModel = false }) { Text("Cancel") } },
                containerColor = PanelRaised
            )
        }
        if (clearHistoryConfirm) {
            AlertDialog(
                onDismissRequest = { clearHistoryConfirm = false },
                title = { Text("Clear conversation history?") },
                text = { Text("This cannot be undone. Saved memories and documents remain. Personal facts learned from this chat keep their values, but their copied source text is removed — forget them in Memory if you want them gone.", color = Muted) },
                confirmButton = { Button(onClick = { clearHistoryConfirm = false; viewModel.clearConversationHistory() }, colors = ButtonDefaults.buttonColors(containerColor = Danger)) { Text("Clear history") } },
                dismissButton = { TextButton(onClick = { clearHistoryConfirm = false }) { Text("Cancel") } },
                containerColor = PanelRaised
            )
        }
        editingConversation?.let { conversation ->
            AlertDialog(
                onDismissRequest = { editingConversation = null },
                title = { Text("Rename conversation") },
                text = { OutlinedTextField(value = editTitle, onValueChange = { editTitle = it.take(100) }, singleLine = true, label = { Text("Title") }) },
                confirmButton = { Button(onClick = { viewModel.renameConversation(conversation, editTitle); editingConversation = null }) { Text("Save") } },
                dismissButton = { TextButton(onClick = { editingConversation = null }) { Text("Cancel") } },
                containerColor = PanelRaised
            )
        }
    }
}

@Composable
private fun ChatScreen(
    state: MainUiState,
    onSend: (String) -> Unit,
    onStop: () -> Unit,
    onConfirmAction: () -> Unit,
    onCancelAction: () -> Unit,
    onPermission: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onChooseApp: (String, Boolean) -> Unit,
    onFeedback: (ChatMessage, Int) -> Unit,
    onAttach: () -> Unit,
    onToggleSpeech: () -> Unit,
    onCancelSpeech: () -> Unit,
    onStartSpeechHold: () -> Unit,
    onStopSpeechHold: () -> Unit,
    speechText: String,
    speechStatus: String,
    speechListening: Boolean,
    onConsumeSpeech: () -> Unit,
    onSpeak: (String) -> Unit,
    onStopSpeaking: () -> Unit,
    speechOutputAvailable: Boolean
) {
    var draft by rememberSaveable(state.selectedConversationId) { mutableStateOf("") }
    val listState = rememberLazyListState()
    val sendMessage: (String) -> Unit = { message -> onCancelSpeech(); onSend(message) }
    LaunchedEffect(speechText) { if (speechText.isNotBlank()) draft = speechText.take(8_000) }
    LaunchedEffect(state.selectedConversationId) { draft = ""; onConsumeSpeech() }
    LaunchedEffect(state.messages.size, state.streamingText.length, state.actionPlan, state.statusMessage) {
        val extra = if (state.generating || state.actionPlan != null || state.statusMessage.isNotBlank()) 1 else 0
        val last = (state.messages.size + extra).coerceAtLeast(0)
        if (last > 0) listState.scrollToItem(last)
    }

    Column(Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (state.messages.isEmpty()) item { WelcomeCard(state.modelInfo, onQuickPrompt = sendMessage) }
            itemsIndexed(state.messages, key = { _, message -> "message-${message.id}" }) { _, message ->
                MessageBubble(
                    message = message,
                    onFeedback = { onFeedback(message, it) },
                    onSpeak = onSpeak,
                    onStopSpeaking = onStopSpeaking,
                    canSpeak = speechOutputAvailable
                )
            }
            if (state.generating) item(key = "streaming") { StreamingBubble(state.streamingText) }
            state.actionPlan?.let { plan ->
                if (state.actionConfirmationRequired || state.actionPermission != null || state.actionSettings != null || state.actionChoices.isNotEmpty() || state.actionAuthorizationStarted) {
                    item(key = "action-${plan.title}-${state.actionRequest}") {
                        ActionConfirmationCard(
                            state = state,
                            requireConfirmation = state.actionConfirmationRequired,
                            onConfirm = onConfirmAction,
                            onCancel = onCancelAction,
                            onPermission = onPermission,
                            onOpenSettings = onOpenSettings,
                            onChooseApp = onChooseApp
                        )
                    }
                } else if (state.actionBusy) {
                    item(key = "auto-action-${plan.title}") { Text("NOVA is performing ${plan.title.lowercase()}…", color = Sky, fontSize = 12.sp, modifier = Modifier.padding(start = 48.dp)) }
                }
            }
            if (state.statusMessage.isNotBlank()) item(key = "chat-status-${state.statusMessage}") {
                StatusBanner(state.statusMessage, state.statusIsError)
            }
            if (state.performanceSummary.isNotBlank()) item(key = "performance") {
                Text(state.performanceSummary, color = Muted, fontSize = 11.sp, modifier = Modifier.padding(start = 48.dp, bottom = 4.dp))
            }
            item { Spacer(Modifier.height(2.dp)) }
        }

        if (speechStatus.isNotBlank()) {
            Text(speechStatus, color = if (speechStatus.contains("unavailable", true) || speechStatus.contains("denied", true)) Muted else Sky, fontSize = 11.sp, modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 4.dp))
        }
        Composer(
            draft = draft,
            onDraftChange = { draft = it.take(8_000) },
            onSend = {
                val message = draft.trim()
                if (message.isNotBlank() && !state.generating && !state.processingMessage && !state.actionBusy && !state.importingModel && !state.importingSpeechModel && !state.deletingSpeechModel && !state.importingDocument && !state.fileOperationBusy && !state.modelMaintenanceBusy && !state.benchmarking) { sendMessage(message); draft = ""; onConsumeSpeech() }
            },
            onStop = onStop,
            isGenerating = state.generating || state.processingMessage || state.benchmarking,
            isBusy = state.processingMessage || state.actionBusy || state.importingModel || state.importingSpeechModel || state.deletingSpeechModel || state.importingDocument || state.fileOperationBusy || state.modelMaintenanceBusy || state.benchmarking,
            onAttach = onAttach,
            onToggleSpeech = onToggleSpeech,
            onStartSpeechHold = onStartSpeechHold,
            onStopSpeechHold = onStopSpeechHold,
            speechListening = speechListening,
            speechEnabled = state.settings.speechEnabled,
            executionMode = state.executionMode
        )
    }
}

@Composable
private fun WelcomeCard(model: ModelInfo, onQuickPrompt: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(13.dp)) {
        Spacer(Modifier.height(12.dp))
        Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(25.dp)) {
            Column(Modifier.fillMaxWidth().padding(22.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(13.dp)) {
                    NovaMark(Modifier.size(54.dp))
                    Column {
                        Text("Your private AI,", fontSize = 23.sp, fontWeight = FontWeight.SemiBold)
                        Text("right here on this phone.", color = Mint, fontSize = 17.sp, fontWeight = FontWeight.Medium)
                    }
                }
                Text("NOVA runs the SEED ZERO assistant locally. Import a compatible Qwen2.5 GGUF model to begin; no model is bundled or downloaded for you.", color = Muted, fontSize = 14.sp, lineHeight = 20.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
                    StatusDot(if (model.engineAvailable) Mint else Danger)
                    Text(if (model.engineAvailable) "Native engine ${if (model.imported) "ready for your model" else "ready · model not imported"}" else "Native engine unavailable in this build", fontSize = 12.sp, color = if (model.engineAvailable) Mint else Danger)
                }
            }
        }
        Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF0D1820)), shape = RoundedCornerShape(20.dp)) {
            Column(Modifier.padding(17.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("DESIGNED FOR OFFLINE USE", color = Mint, fontWeight = FontWeight.Bold, fontSize = 10.sp, letterSpacing = 1.5.sp)
                Text("No Internet permission · no account · no cloud backup · conversations stay in local storage.", color = Muted, fontSize = 12.sp, lineHeight = 17.sp)
            }
        }
        Text("Try a question", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(start = 3.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            MiniPrompt("Check my battery", onClick = { onQuickPrompt("How much battery is left?") })
            MiniPrompt("What time is it?", onClick = { onQuickPrompt("What time is it?") })
        }
    }
}

@Composable
private fun MiniPrompt(text: String, onClick: () -> Unit) {
    AssistChip(onClick = onClick, label = { Text(text, fontSize = 11.sp) }, colors = androidx.compose.material3.AssistChipDefaults.assistChipColors(containerColor = PanelRaised, labelColor = Color.White))
}

@Composable
private fun MessageBubble(
    message: ChatMessage,
    onFeedback: (Int) -> Unit,
    onSpeak: (String) -> Unit,
    onStopSpeaking: () -> Unit,
    canSpeak: Boolean
) {
    val user = message.role == "user"
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (user) Arrangement.End else Arrangement.Start, verticalAlignment = Alignment.Top) {
        if (!user) {
            NovaMark(Modifier.padding(top = 4.dp).size(30.dp))
            Spacer(Modifier.width(8.dp))
        }
        Column(Modifier.fillMaxWidth(0.88f), horizontalAlignment = if (user) Alignment.End else Alignment.Start) {
            Card(
                colors = CardDefaults.cardColors(containerColor = if (user) Color(0xFF17352F) else Panel),
                shape = RoundedCornerShape(topStart = 19.dp, topEnd = 19.dp, bottomStart = if (user) 19.dp else 5.dp, bottomEnd = if (user) 5.dp else 19.dp)
            ) {
                SelectionContainer {
                    Text(message.content, modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp), fontSize = 14.sp, lineHeight = 20.sp, color = Color(0xFFE8EFF4))
                }
            }
            if (!user) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.padding(start = 4.dp, top = 2.dp)) {
                    TextButton(onClick = { onFeedback(1) }, contentPadding = PaddingValues(horizontal = 7.dp, vertical = 0.dp)) { Text(if (message.feedback > 0) "✓ Useful" else "Useful", fontSize = 10.sp, color = if (message.feedback > 0) Mint else Muted) }
                    TextButton(onClick = { onFeedback(-1) }, contentPadding = PaddingValues(horizontal = 7.dp, vertical = 0.dp)) { Text(if (message.feedback < 0) "✓ Not right" else "Not right", fontSize = 10.sp, color = if (message.feedback < 0) Sky else Muted) }
                    if (canSpeak) {
                        TextButton(onClick = { onSpeak(message.content) }, contentPadding = PaddingValues(horizontal = 7.dp, vertical = 0.dp)) { Text("Speak", fontSize = 10.sp, color = Muted) }
                        TextButton(onClick = onStopSpeaking, contentPadding = PaddingValues(horizontal = 7.dp, vertical = 0.dp)) { Text("Stop voice", fontSize = 10.sp, color = Muted) }
                    }
                }
            }
        }
    }
}

@Composable
private fun StreamingBubble(text: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        NovaMark(Modifier.padding(top = 5.dp).size(30.dp))
        Spacer(Modifier.width(8.dp))
        Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(18.dp, 18.dp, 18.dp, 5.dp)) {
            Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (text.isBlank()) CircularProgressIndicator(Modifier.size(14.dp), color = Mint, strokeWidth = 2.dp)
                Text(text.ifBlank { "Thinking locally…" }, fontSize = 14.sp, lineHeight = 20.sp)
            }
        }
    }
}

@Composable
private fun ActionConfirmationCard(
    state: MainUiState,
    requireConfirmation: Boolean,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
    onPermission: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onChooseApp: (String, Boolean) -> Unit
) {
    val plan = state.actionPlan ?: return
    var rememberChoice by remember(plan.action) { mutableStateOf(false) }
    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF18272A)), shape = RoundedCornerShape(19.dp), border = BorderStroke(1.dp, Color(0xFF37665D))) {
        Column(Modifier.fillMaxWidth().padding(15.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (requireConfirmation) "REVIEW BEFORE ANDROID ACTION" else "ANDROID ACCESS / APP CHOICE", color = Mint, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.1.sp)
            }
            Text(plan.title, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
            Text(plan.explanation, color = Muted, fontSize = 12.sp, lineHeight = 17.sp)
            if (plan.routineSteps.isNotEmpty()) {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color(0xFF0E181D)).padding(10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    plan.routineSteps.forEachIndexed { index, step -> Text("${index + 1}. $step", fontSize = 12.sp, color = Color(0xFFE0EBEE)) }
                }
            }
            if (state.actionPermission != null) {
                Text(if (requireConfirmation) "Android permission is needed after your confirmation." else "Android must ask you for this permission before the requested low-risk action can continue.", color = Sky, fontSize = 12.sp)
                OutlinedButton(onClick = { onPermission(state.actionPermission) }, modifier = Modifier.fillMaxWidth()) { Text("Request Android permission") }
                OutlinedButton(onClick = onCancel, enabled = !state.actionBusy, modifier = Modifier.fillMaxWidth()) { Text("Cancel pending action") }
            } else if (state.actionSettings != null) {
                Text(state.statusMessage, color = Sky, fontSize = 12.sp)
                Button(onClick = onOpenSettings, modifier = Modifier.fillMaxWidth()) { Text("Open Android settings") }
                OutlinedButton(onClick = onCancel, enabled = !state.actionBusy, modifier = Modifier.fillMaxWidth()) { Text("Cancel pending action") }
            } else if (state.actionAuthorizationStarted) {
                Text("Waiting for you to return from Android settings. NOVA will ask you to confirm again before applying the action.", color = Sky, fontSize = 12.sp)
                OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) { Text("Cancel pending action") }
            } else if (state.actionChoices.isNotEmpty()) {
                Text("Choose the accessible installed app you meant:", color = Sky, fontSize = 12.sp)
                state.actionChoices.forEach { candidate ->
                    OutlinedButton(onClick = { onChooseApp(candidate.packageName, rememberChoice) }, enabled = !state.actionBusy, modifier = Modifier.fillMaxWidth()) { Text(candidate.label) }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(checked = rememberChoice, onCheckedChange = { rememberChoice = it })
                    Text("Remember this app for this name", color = Muted, fontSize = 11.sp)
                }
                OutlinedButton(onClick = onCancel, enabled = !state.actionBusy, modifier = Modifier.fillMaxWidth()) { Text("Cancel pending action") }
            } else if (requireConfirmation) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(onClick = onConfirm, enabled = !state.actionBusy, modifier = Modifier.weight(1f)) {
                        if (state.actionBusy) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = Ink)
                        else Text("Confirm and run")
                    }
                    OutlinedButton(onClick = onCancel, enabled = !state.actionBusy, modifier = Modifier.weight(0.75f)) { Text("Cancel") }
                }
            } else {
                Text("NOVA is continuing the low-risk action you explicitly requested.", color = Muted, fontSize = 11.sp)
            }
            if (state.actionBusy) Text("Android action in progress…", color = Muted, fontSize = 11.sp)
            Text("NOVA cannot bypass Android permission prompts or screen locks.", color = Muted, fontSize = 10.sp)
        }
    }
}

@Composable
private fun Composer(
    draft: String,
    onDraftChange: (String) -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
    isGenerating: Boolean,
    isBusy: Boolean,
    onAttach: () -> Unit,
    onToggleSpeech: () -> Unit,
    onStartSpeechHold: () -> Unit,
    onStopSpeechHold: () -> Unit,
    speechListening: Boolean,
    speechEnabled: Boolean,
    executionMode: ExecutionMode
) {
    val currentToggleSpeech by rememberUpdatedState(onToggleSpeech)
    val currentStartSpeechHold by rememberUpdatedState(onStartSpeechHold)
    val currentStopSpeechHold by rememberUpdatedState(onStopSpeechHold)
    Column(Modifier.fillMaxWidth().background(Panel).padding(horizontal = 10.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            IconButton(onClick = onAttach, enabled = !isGenerating && !isBusy) { Text("+", color = Mint, fontSize = 25.sp, fontWeight = FontWeight.Light) }
            OutlinedTextField(
                value = draft,
                onValueChange = onDraftChange,
                modifier = Modifier.weight(1f),
                placeholder = { Text("Message NOVA…", color = Muted) },
                shape = RoundedCornerShape(22.dp),
                maxLines = 5,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { if (!isGenerating && !isBusy) onSend() }),
                colors = androidx.compose.material3.TextFieldDefaults.colors(
                    focusedContainerColor = Color(0xFF0D141D),
                    unfocusedContainerColor = Color(0xFF0D141D),
                    focusedIndicatorColor = Mint,
                    unfocusedIndicatorColor = Hairline,
                    cursorColor = Mint,
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White
                )
            )
            if (speechEnabled) {
                val canListen = !isGenerating && !isBusy
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (speechListening) Color(0xFF492326) else Color.Transparent)
                        .pointerInput(canListen) {
                            if (canListen) {
                                var holdStarted = false
                                detectTapGestures(
                                    onLongPress = { holdStarted = true; currentStartSpeechHold() },
                                    onPress = {
                                        tryAwaitRelease()
                                        if (holdStarted) { holdStarted = false; currentStopSpeechHold() }
                                    },
                                    onTap = { currentToggleSpeech() }
                                )
                            }
                        }
                        .semantics {
                            contentDescription = if (speechListening) "Stop offline voice input; tap or hold" else "Offline voice input; tap to toggle or hold to talk"
                            role = Role.Button
                            onClick {
                                if (canListen) { onToggleSpeech(); true } else false
                            }
                        }
                        .padding(horizontal = 10.dp, vertical = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(if (speechListening) "Stop" else "Mic", color = if (speechListening) Danger else Sky, fontSize = 12.sp)
                }
            }
            IconButton(
                onClick = if (isGenerating) onStop else onSend,
                enabled = isGenerating || (!isBusy && draft.isNotBlank()),
                modifier = Modifier.clip(CircleShape).background(if (isGenerating) Color(0xFF492326) else if (!isBusy && draft.isNotBlank()) Mint else PanelRaised)
            ) {
                Icon(if (isGenerating) Icons.Default.Close else Icons.Default.Send, contentDescription = if (isGenerating) "Stop current NOVA operation" else "Send message", tint = if (isGenerating) Danger else if (draft.isNotBlank() && !isBusy) Ink else Muted)
            }
        }
        Text("Messages are local · ${executionMode.footer}", modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 5.dp), fontSize = 9.sp, color = Muted, maxLines = 2, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

@Composable
private fun HistoryScreen(
    state: MainUiState,
    onSearch: (String) -> Unit,
    onSelect: (Long) -> Unit,
    onDelete: (Conversation) -> Unit,
    onRename: (Conversation) -> Unit,
    onClearHistory: () -> Unit
) {
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { PageHeading("Conversations", "Local history · ${state.conversations.size} recent") }
            TextButton(onClick = onClearHistory, enabled = !state.generating && state.conversations.any { it.title != "New conversation" }) { Text("Clear history", color = Danger, fontSize = 11.sp) }
        }
        OutlinedTextField(
            value = state.searchText,
            onValueChange = onSearch,
            modifier = Modifier.fillMaxWidth(),
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = Muted) },
            placeholder = { Text("Search saved messages") },
            singleLine = true,
            shape = RoundedCornerShape(16.dp)
        )
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 20.dp)) {
            if (state.searchText.isNotBlank()) {
                items(state.searchResults, key = { "search-${it.second.id}" }) { (conversation, message) ->
                    CardRow(onClick = { onSelect(conversation.id) }) {
                        Column(Modifier.weight(1f)) {
                            Text(conversation.title, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${message.role}: ${message.content}", color = Muted, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            } else {
                items(state.conversations, key = { "conversation-${it.id}" }) { conversation ->
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(16.dp)) {
                        Row(Modifier.fillMaxWidth().padding(start = 14.dp, top = 9.dp, bottom = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).clickableCompat { onSelect(conversation.id) }.padding(vertical = 5.dp)) {
                                Text(conversation.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(formatDate(conversation.updatedAt), color = Muted, fontSize = 11.sp)
                            }
                            IconButton(onClick = { onRename(conversation) }) { Icon(Icons.Default.Edit, contentDescription = "Rename", tint = Muted) }
                            IconButton(onClick = { onDelete(conversation) }) { Icon(Icons.Default.Delete, contentDescription = "Delete", tint = Danger) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MemoryScreen(state: MainUiState, viewModel: MainViewModel) {
    var addDialog by remember { mutableStateOf(false) }
    var memoryDraft by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable { mutableStateOf("personal") }
    var correctingKey by remember { mutableStateOf<String?>(null) }
    var correctingLabel by remember { mutableStateOf("") }
    var correctingDraft by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        PageHeading("Memory", "Personal knowledge and saved entries · stored locally")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { addDialog = true }, modifier = Modifier.weight(1f)) { Icon(Icons.Default.Add, contentDescription = null); Spacer(Modifier.width(6.dp)); Text("Add memory") }
            OutlinedButton(onClick = viewModel::requestForgetAll, enabled = state.memories.isNotEmpty() || state.personalFacts.isNotEmpty()) { Text("Clear all") }
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(9.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
            item { Text("Personal knowledge", fontSize = 15.sp, fontWeight = FontWeight.SemiBold) }
            item {
                SettingsSwitch(
                    title = "Personal memory",
                    detail = "Learn supported statements such as “My favorite animal is a Lion” and recall them in any conversation without a language model.",
                    checked = state.settings.personalMemoryEnabled,
                    onChecked = viewModel::setPersonalMemoryEnabled
                )
            }
            item {
                SettingsSwitch(
                    title = "Private mode",
                    detail = "Personal knowledge is neither read nor written while private mode is on. Stored facts remain until you clear them.",
                    checked = state.settings.memoryPrivateMode,
                    onChecked = viewModel::setMemoryPrivateMode
                )
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = viewModel::requestPersonalFactImport, enabled = !state.personalImportBusy, modifier = Modifier.weight(1f)) {
                        if (state.personalImportBusy) CircularProgressIndicator(Modifier.size(14.dp), color = Mint, strokeWidth = 2.dp)
                        else Text("Import from chats")
                    }
                    OutlinedButton(onClick = viewModel::requestClearPersonalFacts, enabled = state.personalFacts.isNotEmpty(), modifier = Modifier.weight(1f)) { Text("Clear facts") }
                }
            }
            item {
                Text(
                    "Structured knowledge is stored separately from chat messages. Deleting a source message removes its copied text automatically; the value itself stays until you forget it here.",
                    color = Muted, fontSize = 11.sp, lineHeight = 16.sp
                )
            }
            if (state.personalFacts.isEmpty()) {
                item { EmptyCard("No personal facts yet", "Say “My favorite animal is a Lion” in chat while personal memory is on.") }
            }
            items(state.personalFacts, key = { "fact-${it.key}" }) { fact ->
                Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(17.dp)) {
                    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(fact.label.replaceFirstChar { it.uppercase() }, color = Mint, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                        SelectionContainer { Text(fact.value, fontSize = 15.sp) }
                        Text(
                            "Source: ${if (fact.sourceType == "USER_EDIT") "You (edited)" else "You"} · Learned: ${formatDate(fact.createdAt)}",
                            color = Muted, fontSize = 10.sp
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            TextButton(onClick = { viewModel.showPersonalFactHistory(fact) }) { Text("History", fontSize = 11.sp) }
                            TextButton(onClick = {
                                correctingKey = fact.key
                                correctingLabel = fact.label
                                correctingDraft = fact.value
                            }) { Text("Correct", fontSize = 11.sp) }
                            TextButton(onClick = { viewModel.requestForgetPersonalFact(fact) }) { Text("Forget", fontSize = 11.sp, color = Danger) }
                        }
                    }
                }
            }
            item {
                Spacer(Modifier.height(2.dp))
                Text("Saved memory entries", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            }
            item { Text("NOVA never silently saves personal details here. Use “remember …” in chat and confirm, or add one here.", color = Muted, fontSize = 12.sp, lineHeight = 17.sp) }
            if (state.memories.isEmpty()) item { EmptyCard("No saved memories", "Personal facts and corrections appear here only after you confirm them.") }
            items(state.memories, key = { "memory-${it.id}" }) { memory ->
                Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(17.dp)) {
                    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(memory.category.uppercase(Locale.ROOT), color = Mint, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                            Spacer(Modifier.weight(1f))
                            Text(if (memory.confirmed) "CONFIRMED" else "LOCAL", color = Muted, fontSize = 9.sp)
                            IconButton(onClick = { viewModel.requestDeleteMemory(memory) }, modifier = Modifier.size(34.dp)) { Icon(Icons.Default.Delete, contentDescription = "Delete memory", tint = Danger) }
                        }
                        SelectionContainer { Text(memory.content, fontSize = 14.sp, lineHeight = 19.sp) }
                        Text("Source: ${memory.source} · ${formatDate(memory.updatedAt)}", color = Muted, fontSize = 10.sp)
                    }
                }
            }
        }
    }
    if (addDialog) {
        AlertDialog(
            onDismissRequest = { addDialog = false },
            title = { Text("Add a local memory") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    Text("This information may be included in future answers when relevant.", color = Muted, fontSize = 12.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        FilterChip(selected = category == "personal", onClick = { category = "personal" }, label = { Text("Personal") })
                        FilterChip(selected = category == "knowledge", onClick = { category = "knowledge" }, label = { Text("Knowledge") })
                    }
                    OutlinedTextField(value = memoryDraft, onValueChange = { memoryDraft = it.take(2_000) }, label = { Text("What should NOVA remember?") }, minLines = 3, maxLines = 5)
                }
            },
            confirmButton = {
                Button(onClick = { viewModel.addConfirmedMemory(category, memoryDraft); memoryDraft = ""; addDialog = false }, enabled = memoryDraft.isNotBlank()) { Text("Save on device") }
            },
            dismissButton = { TextButton(onClick = { addDialog = false; memoryDraft = "" }) { Text("Cancel") } },
            containerColor = PanelRaised
        )
    }
    val activeCorrectionKey = correctingKey
    if (activeCorrectionKey != null) {
        AlertDialog(
            onDismissRequest = { correctingKey = null },
            title = { Text("Correct your $correctingLabel") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    Text("The earlier value stays in history. Your chat messages are not edited.", color = Muted, fontSize = 12.sp)
                    OutlinedTextField(value = correctingDraft, onValueChange = { correctingDraft = it.take(100) }, label = { Text("New value") }, singleLine = true)
                }
            },
            confirmButton = {
                Button(onClick = { viewModel.correctPersonalFact(activeCorrectionKey, correctingDraft); correctingKey = null }, enabled = correctingDraft.isNotBlank()) { Text("Save as user edit") }
            },
            dismissButton = { TextButton(onClick = { correctingKey = null }) { Text("Cancel") } },
            containerColor = PanelRaised
        )
    }
    if (state.personalFactHistoryLabel != null) {
        AlertDialog(
            onDismissRequest = viewModel::dismissPersonalFactHistory,
            title = { Text("History · ${state.personalFactHistoryLabel}") },
            text = {
                Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (state.personalFactHistory.isEmpty()) Text("No stored versions.", color = Muted, fontSize = 12.sp)
                    state.personalFactHistory.forEach { entry ->
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(entry.value, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            Text("${entry.sourceType.replace('_', ' ').lowercase(Locale.ROOT)} · ${formatDate(entry.createdAt)}", color = Muted, fontSize = 10.sp)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = viewModel::dismissPersonalFactHistory) { Text("Close") } },
            containerColor = PanelRaised
        )
    }
    state.confirmForgetFact?.let { fact ->
        AlertDialog(
            onDismissRequest = viewModel::cancelForgetPersonalFact,
            title = { Text("Forget your ${fact.label}?") },
            text = { Text("This deletes every stored version of this personal fact. Your chat messages are stored separately and are not deleted.", color = Muted) },
            confirmButton = { Button(onClick = viewModel::confirmForgetPersonalFact, colors = ButtonDefaults.buttonColors(containerColor = Danger)) { Text("Forget fact") } },
            dismissButton = { TextButton(onClick = viewModel::cancelForgetPersonalFact) { Text("Cancel") } },
            containerColor = PanelRaised
        )
    }
    if (state.confirmClearPersonalFacts) {
        AlertDialog(
            onDismissRequest = viewModel::cancelClearPersonalFacts,
            title = { Text("Clear personal knowledge?") },
            text = { Text("This removes every structured personal fact, including its history. Conversations, chat messages and saved memory entries are kept.", color = Muted) },
            confirmButton = { Button(onClick = viewModel::confirmClearPersonalFacts, colors = ButtonDefaults.buttonColors(containerColor = Danger)) { Text("Clear facts") } },
            dismissButton = { TextButton(onClick = viewModel::cancelClearPersonalFacts) { Text("Cancel") } },
            containerColor = PanelRaised
        )
    }
    if (state.personalImportReview) {
        AlertDialog(
            onDismissRequest = viewModel::cancelPersonalFactImport,
            title = { Text("Import personal facts") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Only supported statements from your own messages are listed. Nothing is saved until you confirm, and an older value never replaces a newer confirmed one.", color = Muted, fontSize = 11.sp, lineHeight = 16.sp)
                    Column(Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        state.personalImportCandidates.forEach { candidate ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(
                                    checked = candidate.messageId in state.personalImportSelected,
                                    onCheckedChange = { viewModel.togglePersonalImportCandidate(candidate.messageId) }
                                )
                                Column(Modifier.weight(1f)) {
                                    Text(candidate.label.replaceFirstChar { it.uppercase() }, color = Mint, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                    Text(candidate.value, fontSize = 13.sp)
                                    Text(formatDate(candidate.createdAt), color = Muted, fontSize = 9.sp)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { Button(onClick = viewModel::confirmPersonalFactImport, enabled = state.personalImportSelected.isNotEmpty()) { Text("Import selected") } },
            dismissButton = { TextButton(onClick = viewModel::cancelPersonalFactImport) { Text("Cancel") } },
            containerColor = PanelRaised
        )
    }
}


@Composable
private fun DocumentScreen(state: MainUiState, viewModel: MainViewModel, onPickDocument: () -> Unit, onPickLegacy: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        PageHeading("Documents", "Local text search · ${state.documents.size} stored")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onPickDocument, enabled = !state.importingDocument, modifier = Modifier.weight(1f)) {
                if (state.importingDocument) CircularProgressIndicator(Modifier.size(15.dp), color = Ink, strokeWidth = 2.dp)
                else Icon(Icons.Default.Add, contentDescription = null)
                Spacer(Modifier.width(6.dp)); Text(if (state.importingDocument) "Importing…" else "Import text")
            }
            if (state.importingDocument) OutlinedButton(onClick = viewModel::cancelDocumentImport) { Text("Cancel") }
        }
        OutlinedButton(onClick = onPickLegacy, modifier = Modifier.fillMaxWidth()) { Text("Import legacy Seed Zero JSON backup") }
        Text("Text formats: .txt, .md, .json, .csv, .log · up to 250,000 characters each. PDF/image OCR is not included. Excerpts are retrieved locally when saved context is enabled.", color = Muted, fontSize = 11.sp, lineHeight = 16.sp)
        LazyColumn(verticalArrangement = Arrangement.spacedBy(9.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
            if (state.documents.isEmpty()) item { EmptyCard("No imported documents", "Add text you want NOVA to find later. Nothing is downloaded.") }
            items(state.documents, key = { "document-${it.id}" }) { document ->
                Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(17.dp)) {
                    Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.Top) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(document.title, fontWeight = FontWeight.SemiBold)
                            Text(document.text.take(220).replace('\n', ' '), color = Muted, fontSize = 12.sp, maxLines = 4, overflow = TextOverflow.Ellipsis)
                            Text("${document.text.length} characters · ${formatDate(document.createdAt)}", color = Muted, fontSize = 10.sp)
                        }
                        IconButton(onClick = { viewModel.requestDeleteDocument(document) }) { Icon(Icons.Default.Delete, contentDescription = "Delete document", tint = Danger) }
                    }
                }
            }
        }
    }
}

@Composable
private fun FileScreen(state: MainUiState, viewModel: MainViewModel, onPickFolder: () -> Unit) {
    var query by rememberSaveable { mutableStateOf(state.fileQuery) }
    var searchContents by rememberSaveable { mutableStateOf(state.fileSearchContents) }
    var folderName by rememberSaveable { mutableStateOf("") }
    var selectedDestination by rememberSaveable { mutableStateOf("") }
    var destinationMenu by remember { mutableStateOf(false) }
    var deleteSelection by remember { mutableStateOf(false) }
    var moveSelection by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<ManagedFile?>(null) }
    var renameDraft by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(state.fileQuery) { if (state.fileQuery.isNotBlank()) query = state.fileQuery }
    LaunchedEffect(state.fileSearchContents) { searchContents = state.fileSearchContents }
    LaunchedEffect(state.duplicateSearchComplete) { if (state.duplicateSearchComplete) searchContents = false }
    LaunchedEffect(state.authorizedFolders) {
        if (state.authorizedFolders.none { it.uri == selectedDestination }) selectedDestination = state.authorizedFolders.firstOrNull()?.uri.orEmpty()
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        PageHeading("Files", "SAF-authorized folders only · local processing")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = onPickFolder, modifier = Modifier.weight(1f)) { Icon(Icons.Default.Add, contentDescription = null); Spacer(Modifier.width(6.dp)); Text("Authorize folder") }
            Text("${state.authorizedFolders.size} / 12", color = Muted, fontSize = 11.sp)
        }
        OutlinedButton(onClick = viewModel::openDownloads, modifier = Modifier.fillMaxWidth()) { Text("Open Android Downloads") }
        Text("Opens Android's Downloads app; it does not grant NOVA access. Android may restrict selecting the Downloads root; choose an allowed folder or individual file instead.", color = Muted, fontSize = 10.sp, lineHeight = 14.sp)
        if (state.authorizedFolders.isEmpty()) EmptyCard("No authorized folders", "Choose a folder with Android's document picker. NOVA will not scan other storage locations.")
        else {
            Text("AUTHORIZED LOCATIONS", color = Muted, fontSize = 9.sp, letterSpacing = 1.sp, fontWeight = FontWeight.Bold)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                state.authorizedFolders.forEach { folder ->
                    Row(Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(10.dp)).padding(horizontal = 10.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(folder.label, modifier = Modifier.weight(1f), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (selectedDestination == folder.uri) Text("Destination", color = Mint, fontSize = 9.sp)
                        TextButton(onClick = { viewModel.revokeFolder(folder) }, enabled = !state.fileOperationBusy) { Text("Revoke", color = Danger, fontSize = 10.sp) }
                    }
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedTextField(value = query, onValueChange = { query = it.take(160) }, modifier = Modifier.weight(1f), singleLine = true, label = { Text(if (searchContents) "Text to find in file contents" else "Find files by type or name") })
            Button(onClick = { viewModel.searchFiles(query, searchContents) }, enabled = query.isNotBlank() && !state.fileOperationBusy) {
                if (state.fileOperationBusy) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = Ink) else Icon(Icons.Default.Search, contentDescription = if (searchContents) "Search authorized text-file contents" else "Search authorized file names")
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = searchContents, onCheckedChange = { searchContents = it }, enabled = !state.fileOperationBusy)
            Text("Search small TXT, MD, CSV, JSON and LOG contents locally · 256 KiB/file, 16 MiB/search", color = Muted, fontSize = 10.sp)
        }
        if (state.fileOperationBusy) {
            OutlinedButton(onClick = viewModel::cancelFileOperation, modifier = Modifier.fillMaxWidth()) { Text("Cancel file operation", color = Danger) }
            state.fileOperationProgress?.let { progress ->
                val byteProgress = progress.expectedBytes?.let { "${formatBytes(progress.bytesProcessed)} / ${formatBytes(it)}" }
                    ?: "${formatBytes(progress.bytesProcessed)} processed"
                Text(
                    "${progress.operation} · ${progress.completedFiles} of ${progress.totalFiles} file(s) · ${progress.currentFileName} · $byteProgress",
                    color = Sky,
                    fontSize = 10.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        AssistChip(
            onClick = viewModel::findDuplicateFiles,
            enabled = state.authorizedFolders.isNotEmpty() && !state.fileOperationBusy,
            label = { Text("Find potential duplicates") }
        )
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            listOf("PDFs" to "pdf", "APKs" to "apk", "ZIPs" to "zip", "Images" to "images", "Large >100 MB" to "larger than 100 MB").forEach { (label, value) ->
                AssistChip(onClick = { query = value; searchContents = false; viewModel.searchFiles(value) }, enabled = !state.fileOperationBusy, label = { Text(label, fontSize = 9.sp) })
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedTextField(value = folderName, onValueChange = { folderName = it.take(100) }, modifier = Modifier.weight(1f), singleLine = true, label = { Text("New folder name") })
            Box {
                OutlinedButton(onClick = { destinationMenu = true }, enabled = state.authorizedFolders.isNotEmpty()) { Text(state.authorizedFolders.firstOrNull { it.uri == selectedDestination }?.label?.take(12) ?: "Choose") }
                DropdownMenu(expanded = destinationMenu, onDismissRequest = { destinationMenu = false }) {
                    state.authorizedFolders.forEach { folder -> DropdownMenuItem(text = { Text(folder.label) }, onClick = { selectedDestination = folder.uri; destinationMenu = false }) }
                }
            }
            Button(onClick = { viewModel.createFileFolder(folderName, selectedDestination); folderName = "" }, enabled = folderName.isNotBlank() && selectedDestination.isNotBlank() && !state.fileOperationBusy) { Text("Create") }
        }
        if (state.selectedFileUris.isNotEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${state.selectedFileUris.size} selected", color = Mint, fontSize = 11.sp, modifier = Modifier.weight(1f))
                TextButton(onClick = { viewModel.copySelectedFiles(selectedDestination) }, enabled = selectedDestination.isNotBlank() && !state.fileOperationBusy) { Text("Copy") }
                TextButton(onClick = { moveSelection = true }, enabled = selectedDestination.isNotBlank() && !state.fileOperationBusy) { Text("Move") }
                TextButton(onClick = { viewModel.createZipFromSelection(selectedDestination, "nova-archive") }, enabled = selectedDestination.isNotBlank() && !state.fileOperationBusy) { Text("ZIP") }
                if (state.selectedFileUris.size == 1 && state.fileResults.firstOrNull { it.uri in state.selectedFileUris }?.name?.endsWith(".zip", true) == true) {
                    TextButton(onClick = { viewModel.extractSelectedZip(selectedDestination) }, enabled = selectedDestination.isNotBlank() && !state.fileOperationBusy) { Text("Extract") }
                }
                TextButton(onClick = { deleteSelection = true }, enabled = !state.fileOperationBusy) { Text("Delete", color = Danger) }
            }
        }
        Text("${state.fileResults.size} result(s) · tap a text file to preview locally; selected-file operations never overwrite existing names.", color = Muted, fontSize = 10.sp)
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp), contentPadding = PaddingValues(bottom = 20.dp)) {
            if (state.duplicateSearchComplete && state.duplicateFileGroups.isEmpty()) {
                item { EmptyCard("No potential duplicates found", "No identical file content was confirmed in this bounded scan. Large, inaccessible or later results may have been skipped by NOVA's per-file and total hash limits.") }
            } else if (state.duplicateFileGroups.isNotEmpty()) {
                item { Text("POTENTIAL DUPLICATE GROUPS · verify names and folders before acting", color = Sky, fontSize = 10.sp, fontWeight = FontWeight.Bold) }
                itemsIndexed(state.duplicateFileGroups) { index, group ->
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(13.dp)) {
                        Column(Modifier.fillMaxWidth().padding(9.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("Group ${index + 1} · ${group.files.size} files · ${formatBytes(group.sizeBytes)} each · matching SHA-256", color = Mint, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                            group.files.forEach { file ->
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(checked = file.uri in state.selectedFileUris, onCheckedChange = { viewModel.toggleFileSelection(file) })
                                    Column(Modifier.weight(1f).clip(RoundedCornerShape(6.dp)).clickableCompat { viewModel.readFilePreview(file) }.padding(vertical = 5.dp)) {
                                        Text(file.name, fontWeight = FontWeight.Medium, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(file.rootUri.take(70), color = Muted, fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    TextButton(onClick = { renameTarget = file; renameDraft = file.name }) { Text("Rename", fontSize = 9.sp) }
                                }
                            }
                        }
                    }
                }
            } else {
                if (state.fileResults.isEmpty()) item { EmptyCard("No file results", "Search PDFs, APKs, ZIPs, images, recent files or names. Only your authorized folders are searched.") }
                items(state.fileResults, key = { "managed-${it.uri}" }) { file ->
                    Row(Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(12.dp)).padding(horizontal = 7.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = file.uri in state.selectedFileUris, onCheckedChange = { viewModel.toggleFileSelection(file) })
                        Column(Modifier.weight(1f).clip(RoundedCornerShape(6.dp)).clickableCompat { viewModel.readFilePreview(file) }.padding(vertical = 5.dp)) {
                            Text(file.name, fontWeight = FontWeight.Medium, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${formatBytes(file.sizeBytes)} · ${file.rootUri.take(54)}", color = Muted, fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        TextButton(onClick = { renameTarget = file; renameDraft = file.name }) { Text("Rename", fontSize = 9.sp) }
                    }
                }
            }
        }
    }
    if (deleteSelection) AlertDialog(
        onDismissRequest = { deleteSelection = false },
        title = { Text("Delete selected files?") },
        text = { Text("This permanently deletes ${state.selectedFileUris.size} selected file(s) from the authorized folder(s). NOVA will not delete folders or files outside those selections.", color = Muted) },
        confirmButton = { Button(onClick = { deleteSelection = false; viewModel.deleteSelectedFiles() }, colors = ButtonDefaults.buttonColors(containerColor = Danger)) { Text("Delete files") } },
        dismissButton = { TextButton(onClick = { deleteSelection = false }) { Text("Cancel") } },
        containerColor = PanelRaised
    )
    if (moveSelection) AlertDialog(
        onDismissRequest = { moveSelection = false },
        title = { Text("Move selected files?") },
        text = { Text("NOVA will copy each file into the selected authorized folder, then remove its source only if the copy succeeds. Continue?", color = Muted) },
        confirmButton = { Button(onClick = { moveSelection = false; viewModel.copySelectedFiles(selectedDestination, move = true) }) { Text("Move files") } },
        dismissButton = { TextButton(onClick = { moveSelection = false }) { Text("Cancel") } },
        containerColor = PanelRaised
    )
    renameTarget?.let { file -> AlertDialog(
        onDismissRequest = { renameTarget = null },
        title = { Text("Rename file") },
        text = { OutlinedTextField(value = renameDraft, onValueChange = { renameDraft = it.take(120) }, singleLine = true, label = { Text("New name") }) },
        confirmButton = { Button(onClick = { viewModel.renameFile(file.uri, renameDraft); renameTarget = null }) { Text("Rename") } },
        dismissButton = { TextButton(onClick = { renameTarget = null }) { Text("Cancel") } },
        containerColor = PanelRaised
    ) }
    state.filePreview?.let { (title, text) -> AlertDialog(
        onDismissRequest = viewModel::closeFilePreview,
        title = { Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = { SelectionContainer { Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) { Text(text, fontSize = 12.sp, lineHeight = 17.sp) } } },
        confirmButton = { TextButton(onClick = viewModel::closeFilePreview) { Text("Close") } },
        containerColor = PanelRaised
    ) }
}

@Composable
private fun RoutineScreen(state: MainUiState, viewModel: MainViewModel) {
    var showCreate by remember { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf("") }
    var commands by rememberSaveable { mutableStateOf("") }
    var deleteCandidate by remember { mutableStateOf<StoredRoutine?>(null) }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        PageHeading("Routines", "Named actions · authorization is exact and locally stored")
        Button(onClick = { showCreate = true }, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Default.Add, contentDescription = null); Spacer(Modifier.width(6.dp)); Text("Create routine") }
        Text("Routines are manual by default. In Trusted Routines mode, only an exact routine you authorize can run automatically, with a four-step and ten-runs-per-day limit. Sensitive actions cannot be trusted.", color = Muted, fontSize = 12.sp, lineHeight = 17.sp)
        LazyColumn(verticalArrangement = Arrangement.spacedBy(9.dp), contentPadding = PaddingValues(bottom = 20.dp)) {
            if (state.routines.isEmpty()) item { EmptyCard("No routines yet", "Create a routine with supported actions, then say “run routine [name]” in chat.") }
            items(state.routines, key = { "routine-${it.id}" }) { routine ->
                Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(17.dp)) {
                    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(routine.name, fontWeight = FontWeight.SemiBold)
                                Text("${routine.commands.size} saved steps", color = Muted, fontSize = 11.sp)
                            }
                            Switch(checked = routine.enabled, onCheckedChange = { viewModel.setRoutineEnabled(routine, it) })
                            IconButton(onClick = { deleteCandidate = routine }) { Icon(Icons.Default.Delete, contentDescription = "Delete routine", tint = Danger) }
                        }
                        routine.commands.forEachIndexed { index, command -> Text("${index + 1}. $command", color = Muted, fontSize = 12.sp) }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Authorize as trusted routine", fontSize = 12.sp)
                                Text("Only safe exact steps · maximum 4 steps / 10 runs per day", color = Muted, fontSize = 10.sp)
                            }
                            Switch(checked = routine.trusted, onCheckedChange = { viewModel.setRoutineTrusted(routine, it) }, enabled = routine.enabled)
                        }
                        OutlinedButton(onClick = { viewModel.submitMessage("Run routine ${routine.name}") }, enabled = routine.enabled, modifier = Modifier.fillMaxWidth()) { Text(if (routine.trusted && state.executionMode == ExecutionMode.TRUSTED_ROUTINES) "Run trusted routine" else "Review and run") }
                    }
                }
            }
        }
    }
    if (showCreate) {
        AlertDialog(
            onDismissRequest = { showCreate = false },
            title = { Text("Create a routine") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it.take(64) }, label = { Text("Routine name") }, singleLine = true)
                    OutlinedTextField(value = commands, onValueChange = { commands = it.take(2_400) }, label = { Text("One supported action per line") }, minLines = 4, maxLines = 7)
                    Text("Examples: Turn on flashlight · Set media volume to 30% · Open calculator · Open Wi-Fi settings. Alarm/timer steps open Android Clock for review.", color = Muted, fontSize = 11.sp, lineHeight = 16.sp)
                }
            },
            confirmButton = { Button(onClick = { viewModel.saveRoutine(name, commands.lines().map(String::trim).filter(String::isNotBlank)); showCreate = false; name = ""; commands = "" }, enabled = name.isNotBlank() && commands.isNotBlank()) { Text("Save routine") } },
            dismissButton = { TextButton(onClick = { showCreate = false }) { Text("Cancel") } },
            containerColor = PanelRaised
        )
    }
    deleteCandidate?.let { routine ->
        ConfirmDeleteDialog("Delete routine?", "${routine.name} · ${routine.commands.size} steps", onConfirm = { viewModel.deleteRoutine(routine); deleteCandidate = null }, onDismiss = { deleteCandidate = null })
    }
}

@Composable
private fun InstalledAppsCard(state: MainUiState, viewModel: MainViewModel) {
    var filter by rememberSaveable { mutableStateOf("") }
    val visible = state.installedApps.filter { app ->
        filter.isBlank() || app.label.contains(filter, true) || app.packageName.contains(filter, true) || app.aliases.any { it.contains(filter, true) }
    }
    SettingsCard("Installed application registry", "${state.installedApps.size} launcher-visible app(s) · refreshed when this screen opens. Android package visibility may hide apps inside GBox or another container.") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(value = filter, onValueChange = { filter = it.take(64) }, modifier = Modifier.weight(1f), singleLine = true, label = { Text("Find an installed app") })
            TextButton(onClick = viewModel::refreshApps) { Text("Refresh") }
        }
        if (state.installedApps.isEmpty()) {
            Text("No accessible launcher applications were returned by Android. NOVA will not guess an installed package.", color = Muted, fontSize = 11.sp)
        } else {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(visible, key = { "app-${it.packageName}" }) { app ->
                    var aliases by rememberSaveable(app.packageName) { mutableStateOf(app.aliases.joinToString(", ")) }
                    Column(Modifier.fillMaxWidth().background(Color(0xFF0D141D), RoundedCornerShape(12.dp)).padding(10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(app.label, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                        Text(app.packageName, color = Muted, fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (app.lastSuccessfulLaunch != null) Text("Last launch request accepted ${formatDate(app.lastSuccessfulLaunch)}", color = Muted, fontSize = 9.sp)
                        OutlinedTextField(value = aliases, onValueChange = { aliases = it.take(320) }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Aliases, separated by commas") })
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            TextButton(onClick = { viewModel.setAppAliases(app.packageName, aliases) }) { Text("Save aliases") }
                            val name = AppResolver.normalize(app.label)
                            val looksBrowser = name.contains("browser") || name.contains("chrome") || name.contains("internet") || app.packageName in setOf("com.android.chrome", "com.huawei.browser", "com.android.browser")
                            if (looksBrowser) TextButton(onClick = { viewModel.setPreferredApp("browser", app.packageName) }) { Text("Use as browser") }
                        }
                    }
                }
                if (visible.isEmpty()) item { Text("No accessible app matches that filter.", color = Muted, fontSize = 11.sp) }
            }
        }
    }
}

@Composable
private fun DeviceScreen(state: MainUiState, viewModel: MainViewModel) {
    val snapshot = state.deviceSnapshot
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        PageHeading("Device control", "Local app registry · policy · Android capability checks")
        SettingsCard("Execution policy · ${state.executionMode.title}", state.executionMode.footer) {
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                FilterChip(selected = state.executionMode == ExecutionMode.MANUAL, onClick = { viewModel.setExecutionMode(ExecutionMode.MANUAL) }, label = { Text("Manual", fontSize = 10.sp) })
                FilterChip(selected = state.executionMode == ExecutionMode.SMART, onClick = { viewModel.setExecutionMode(ExecutionMode.SMART) }, label = { Text("Smart", fontSize = 10.sp) })
                FilterChip(selected = state.executionMode == ExecutionMode.TRUSTED_ROUTINES, onClick = { viewModel.setExecutionMode(ExecutionMode.TRUSTED_ROUTINES) }, label = { Text("Trusted routines", fontSize = 10.sp) })
            }
            Text("Smart mode runs only allowlisted, directly requested low-risk actions. Messages, posts, sharing, purchases, installs, security changes and destructive file operations still require explicit confirmation. Android permissions, locks and authentication are never bypassed.", color = Muted, fontSize = 11.sp, lineHeight = 16.sp)
        }
        InstalledAppsCard(state, viewModel)
        if (snapshot == null) EmptyCard("Device readings unavailable", "Tap refresh to query Android's current battery and storage status.")
        else {
            Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(19.dp)) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(13.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(snapshot.batteryPercent?.let { "$it%" } ?: "Battery unavailable", fontSize = 27.sp, fontWeight = FontWeight.Bold)
                            Text(when (snapshot.charging) { true -> "Charging"; false -> "Not charging"; null -> "Charge state unavailable" }, color = Muted, fontSize = 12.sp)
                        }
                        OutlinedButton(onClick = viewModel::refreshDevice) { Text("Refresh") }
                    }
                    HorizontalDivider(color = Hairline)
                    DeviceFact("Battery temperature", snapshot.batteryTemperatureC?.let { "%.1f °C".format(Locale.ROOT, it) } ?: "Not reported")
                    DeviceFact("Available RAM", formatBytes(snapshot.availableRamBytes))
                    DeviceFact("NOVA memory use", formatBytes(snapshot.appPssBytes))
                    DeviceFact("Free internal storage", "${formatBytes(snapshot.availableStorageBytes)} / ${formatBytes(snapshot.totalStorageBytes)}")
                    DeviceFact("Thermal status", snapshot.thermalStatus)
                    DeviceFact("Network state", snapshot.network)
                    DeviceFact("Local time", snapshot.currentTime)
                    DeviceFact("Device", "${snapshot.deviceModel} · Android ${snapshot.androidVersion}")
                }
            }
        }
        Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF0D1820)), shape = RoundedCornerShape(18.dp)) {
            Column(Modifier.padding(15.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("DEVICE ACTION BOUNDARIES", color = Mint, fontWeight = FontWeight.Bold, fontSize = 10.sp, letterSpacing = 1.sp)
                Text("Ask in chat: “Open camera”, “Open Facebook”, “Turn on flash”, “Search the web for …” or “Find my PDFs”. The selected execution policy controls whether a low-risk action runs immediately.", color = Muted, fontSize = 12.sp, lineHeight = 17.sp)
                Text("Android permission prompts, app-choice ambiguity, lock screens, authentication, posting, sending, payments, installations and destructive file operations are not bypassed.", color = Muted, fontSize = 11.sp, lineHeight = 16.sp)
            }
        }
        Text("RECENT DEVICE ACTIONS", color = Muted, fontSize = 10.sp, letterSpacing = 1.2.sp, fontWeight = FontWeight.Bold)
        LazyColumn(verticalArrangement = Arrangement.spacedBy(7.dp), contentPadding = PaddingValues(bottom = 22.dp)) {
            if (state.actionHistory.isEmpty()) item { Text("No device actions recorded.", color = Muted, fontSize = 12.sp) }
            items(state.actionHistory.take(30), key = { "action-${it.id}" }) { action ->
                Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(14.dp)) {
                    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(action.request, fontWeight = FontWeight.Medium, fontSize = 13.sp)
                        Text("${action.status} · ${action.result}", color = Muted, fontSize = 11.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        Text(formatDate(action.createdAt), color = Muted, fontSize = 9.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun ModelScreen(state: MainUiState, viewModel: MainViewModel, onPickModel: () -> Unit, onDelete: () -> Unit) {
    val info = state.modelInfo
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        PageHeading("Local model", "GGUF · private app storage · ARM64")
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp)) {
                    Column(Modifier.fillMaxWidth().padding(17.dp), verticalArrangement = Arrangement.spacedBy(11.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("SEED ZERO engine", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                                Text(if (info.engineAvailable) "Pinned llama.cpp · optimized ARM64 CPU inference" else "Native engine is missing from this APK", color = if (info.engineAvailable) Muted else Danger, fontSize = 11.sp)
                            }
                            StatusDot(if (info.engineAvailable) Mint else Danger)
                        }
                        HorizontalDivider(color = Hairline)
                        Text(if (info.imported) info.name.ifBlank { "Imported GGUF model" } else "No model imported", fontWeight = FontWeight.Medium)
                        if (info.imported) Text("${info.sizeLabel} · ${if (info.loaded) "loaded in RAM" else "stored on device, not loaded"}", color = if (info.loaded) Mint else Muted, fontSize = 12.sp)
                        if (info.metadataName.isNotBlank()) Text("GGUF model metadata: ${info.metadataName}", color = Sky, fontSize = 12.sp)
                        Text("Import a Qwen2.5 instruction GGUF, for example qwen2.5-1.5b-instruct-q3_k_m.gguf or a smaller 0.5B quantized GGUF. Choose the file yourself; NOVA never downloads a model.", color = Muted, fontSize = 12.sp, lineHeight = 17.sp)
                        Text("A valid GGUF header is only a file check. llama.cpp validates architecture and available memory when you load it. Keep free space for a safe copy; your previous model is preserved until the new one loads successfully.", color = Muted, fontSize = 11.sp, lineHeight = 16.sp)
                        if (state.importingModel) {
                            val progress = state.importProgress
                            Text(if (progress == null || progress.total <= 0) "Importing model…" else "Copying ${formatBytes(progress.copied)} of ${formatBytes(progress.total)}", color = Sky, fontSize = 12.sp)
                            CircularProgressIndicator(Modifier.size(20.dp), color = Mint, strokeWidth = 2.dp)
                            OutlinedButton(onClick = viewModel::cancelModelImport, modifier = Modifier.fillMaxWidth()) { Text("Cancel import") }
                        } else {
                            Button(onClick = onPickModel, enabled = info.engineAvailable && !state.actionBusy && !state.generating && !state.processingMessage && !state.importingSpeechModel && !state.benchmarking && !state.modelMaintenanceBusy && state.actionPlan == null, modifier = Modifier.fillMaxWidth()) { Text(if (info.imported) "Import / replace model" else "Choose GGUF model") }
                            if (info.imported) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                    FilledTonalButton(onClick = viewModel::loadModel, enabled = info.engineAvailable && !info.loaded && !state.actionBusy && !state.generating && !state.importingSpeechModel && !state.benchmarking && !state.modelMaintenanceBusy && state.actionPlan == null, modifier = Modifier.weight(1f)) { Text(if (info.loaded) "Loaded" else "Load") }
                                    OutlinedButton(onClick = viewModel::unloadModel, enabled = info.loaded && !state.actionBusy && !state.generating && !state.importingSpeechModel && !state.benchmarking && !state.modelMaintenanceBusy && state.actionPlan == null, modifier = Modifier.weight(1f)) { Text("Unload from RAM") }
                                }
                                OutlinedButton(onClick = onDelete, enabled = !state.actionBusy && !state.generating && !state.importingSpeechModel && !state.benchmarking && !state.modelMaintenanceBusy && state.actionPlan == null, modifier = Modifier.fillMaxWidth()) { Text("Delete stored model", color = Danger) }
                            }
                        }
                    }
                }
            }
            if (state.modelMaintenanceBusy) item {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    CircularProgressIndicator(Modifier.size(16.dp), color = Mint, strokeWidth = 2.dp)
                    Text("Responding to Android's memory request…", color = Sky, fontSize = 12.sp)
                }
            }
            if (!info.engineAvailable) item {
                StatusBanner("This APK cannot run local inference. Rebuild through the NOVA Android workflow with the pinned llama.cpp source step enabled.", true)
            }
            item { PerformanceControls(state.settings, viewModel) }
            item { BenchmarkCard(state, viewModel) }
            item {
                Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF0D1820)), shape = RoundedCornerShape(18.dp)) {
                    Column(Modifier.padding(15.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("DEVICE CARE", color = Sky, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
                        Text("Warm requests reuse the loaded model and compatible KV prefix. The default inactivity timeout is 5 minutes; manual unload and Android memory-pressure unload remain available. Performance varies with model quantization, free RAM, thermal state and background apps.", color = Muted, fontSize = 11.sp, lineHeight = 16.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun PerformanceControls(settings: AppSettings, viewModel: MainViewModel) {
    val customUpdate: ((AppSettings) -> AppSettings) -> Unit = { transform ->
        viewModel.updateSettings { current -> transform(current).copy(performanceProfile = "custom") }
    }
    Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
        SettingsCard("Performance profile", "Model threads, prompt size and response length trade speed, heat and battery use.") {
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    listOf("ultra_fast" to "Ultra Fast", "balanced" to "Balanced").forEach { (value, label) ->
                        FilterChip(selected = settings.performanceProfile == value, onClick = { viewModel.selectPerformanceProfile(value) }, label = { Text(label, fontSize = 11.sp) })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    listOf("high_quality" to "High Quality", "custom" to "Custom").forEach { (value, label) ->
                        FilterChip(selected = settings.performanceProfile == value, onClick = { viewModel.selectPerformanceProfile(value) }, label = { Text(label, fontSize = 11.sp) })
                    }
                }
            }
            Text(when (settings.performanceProfile) {
                "ultra_fast" -> "2 threads · 512 context · 48-token reply · minimal history · fast response mode."
                "high_quality" -> "4 threads · 2,048 context · 192-token reply · up to 4 recent turns."
                "custom" -> "Manual values are active. The benchmark can suggest a measured thread count."
                else -> "3 threads · 1,024 context · 96-token reply · 3 recent turns · temperature 0.6."
            }, color = Muted, fontSize = 11.sp, lineHeight = 16.sp)
        }
        SettingsCard("CPU threads", "Start at 3. Use the benchmark below to measure 2, 3 and 4 threads on this device.") {
            ChipChoices(listOf(1, 2, 3, 4), settings.cpuThreads) { value -> customUpdate { it.copy(cpuThreads = value) } }
        }
        SettingsCard("Context and response", "Fit is checked with the imported model tokenizer; oldest history is trimmed before the current request.") {
            Text("Context tokens", color = Muted, fontSize = 11.sp)
            ChipChoices(listOf(512, 768, 1_024, 1_536, 2_048), settings.contextTokens) { value -> customUpdate { it.copy(contextTokens = value) } }
            Text("Maximum response tokens", color = Muted, fontSize = 11.sp)
            ChipChoices(listOf(48, 64, 96, 128, 192, 256), settings.maxTokens) { value -> customUpdate { it.copy(maxTokens = value) } }
            Text("Recent conversation turns: ${settings.conversationTurns}", color = Muted, fontSize = 11.sp)
            ChipChoices(listOf(0, 1, 2, 3, 4, 6, 8), settings.conversationTurns) { value -> customUpdate { it.copy(conversationTurns = value) } }
        }
        SettingsCard("Prompt processing batch", "The value is capped to the actual context and native micro-batch size.") {
            ChipChoices(listOf(32, 64, 128, 256, 512), settings.promptBatchSize) { value -> customUpdate { it.copy(promptBatchSize = value) } }
        }
        SettingsCard("Temperature", "Lower values are more deterministic; temperature does not change native prompt speed.") {
            Text("${"%.2f".format(java.util.Locale.ROOT, settings.temperature)}", color = Mint, fontSize = 12.sp)
            Slider(value = settings.temperature, onValueChange = { value -> customUpdate { it.copy(temperature = value) } }, valueRange = 0.1f..1.2f, steps = 10)
        }
        SettingsCard("Model inactivity timeout", "The loaded model stays warm between messages, then unloads from RAM after this idle period. The stored model and data are kept.") {
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                listOf(0, 60, 180).forEach { seconds ->
                    FilterChip(selected = settings.modelInactivityTimeoutSeconds == seconds, onClick = { customUpdate { it.copy(modelInactivityTimeoutSeconds = seconds) } }, label = { Text(if (seconds == 0) "Off" else "${seconds / 60}m", fontSize = 10.sp) })
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                listOf(300, 600, 1_200).forEach { seconds ->
                    FilterChip(selected = settings.modelInactivityTimeoutSeconds == seconds, onClick = { customUpdate { it.copy(modelInactivityTimeoutSeconds = seconds) } }, label = { Text("${seconds / 60}m", fontSize = 10.sp) })
                }
            }
        }
        SettingsSwitch(
            title = "Fast response mode",
            detail = "Use concise replies and short history. Ask for an expanded answer when needed.",
            checked = settings.fastResponseMode,
            onChecked = { checked -> customUpdate { it.copy(fastResponseMode = checked) } }
        )
    }
}

@Composable
private fun BenchmarkCard(state: MainUiState, viewModel: MainViewModel) {
    SettingsCard("On-device benchmark", "Uses one fixed local prompt and a short generation, with two trials each at 2, 3 and 4 CPU threads. Results are measured on this device; keep it cool and plugged in for repeatable tests.") {
        Button(
            onClick = viewModel::benchmarkModel,
            enabled = state.modelInfo.imported && state.modelInfo.engineAvailable && !state.generating && !state.processingMessage && !state.importingSpeechModel && !state.benchmarking && !state.actionBusy && !state.modelMaintenanceBusy && state.actionPlan == null,
            modifier = Modifier.fillMaxWidth()
        ) { Text(if (state.benchmarking) "Benchmarking…" else "Benchmark CPU threads") }
        if (state.benchmarking) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CircularProgressIndicator(Modifier.size(16.dp), color = Mint, strokeWidth = 2.dp)
                Text("Measuring real prompt and generation time…", color = Sky, fontSize = 11.sp)
                TextButton(onClick = viewModel::stopGeneration) { Text("Stop", color = Danger) }
            }
        }
        state.benchmarkResults.forEach { result ->
            Text(
                "${result.threads} threads · prompt ${"%.1f".format(java.util.Locale.ROOT, result.promptTokensPerSecond)} tok/s · generation ${"%.2f".format(java.util.Locale.ROOT, result.generationTokensPerSecond)} tok/s · init ${result.contextCreationMs}ms",
                color = if (state.benchmarkRecommendation == result.threads) Mint else Muted,
                fontSize = 11.sp,
                lineHeight = 15.sp
            )
        }
        state.benchmarkRecommendation?.let { threads ->
            Text("Fastest stable measured profile: $threads threads, based on prompt processing plus short generation time.", color = Mint, fontSize = 11.sp, lineHeight = 15.sp)
            OutlinedButton(onClick = viewModel::useRecommendedThreads, modifier = Modifier.fillMaxWidth()) { Text("Use $threads threads") }
        }
        if (state.lastModelLoadMs > 0) Text("Last model load: ${state.lastModelLoadMs}ms", color = Muted, fontSize = 10.sp)
    }
}

@Composable
private fun SettingsScreen(state: MainUiState, viewModel: MainViewModel, onPickSpeechModel: () -> Unit) {
    val settings = state.settings
    val update: ((AppSettings) -> AppSettings) -> Unit = viewModel::updateSettings
    var speechBackendMenu by remember { mutableStateOf(false) }
    var confirmRemoveSpeechModel by remember { mutableStateOf(false) }
    var showAccessibilityDisclosure by remember { mutableStateOf(false) }
    val canManageSpeechModel = !state.importingSpeechModel && !state.deletingSpeechModel && !state.speechModelInUse && !state.generating && !state.processingMessage && !state.importingModel && !state.benchmarking && !state.actionBusy && !state.modelMaintenanceBusy && !state.fileOperationBusy && state.actionPlan == null
    LaunchedEffect(Unit) { viewModel.refreshOfflineSpeechModel() }
    val speechBackends = listOf(
        "auto" to "Automatic · Vosk first, Android on-device if available",
        "vosk" to "Vosk · imported local model only",
        "android" to "Android · installed on-device recognizer only"
    )
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        PageHeading("Settings", "Local controls · nothing is uploaded")
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                SettingsCard("Optional screen access", "Off by default. This separate accessibility service can read visible text and activate exact-label controls in other apps after you review a request.") {
                    Text("NOVA consent: ${if (state.accessibilityConsentAccepted) "accepted" else "not accepted"} · Android service: ${if (state.accessibilityServiceEnabled) "enabled" else "disabled"}", color = Muted, fontSize = 12.sp)
                    if (state.accessibilityConsentAccepted) {
                        OutlinedButton(onClick = { viewModel.setAccessibilityConsent(false) }, modifier = Modifier.fillMaxWidth()) { Text("Revoke NOVA consent") }
                        OutlinedButton(onClick = viewModel::openAccessibilitySettings, modifier = Modifier.fillMaxWidth()) { Text("Open Android accessibility settings") }
                    } else {
                        OutlinedButton(onClick = { showAccessibilityDisclosure = true }, modifier = Modifier.fillMaxWidth()) { Text("Review screen access disclosure") }
                    }
                }
            }
            item {
                SettingsSwitch(
                    title = "Use saved memories and documents",
                    detail = "Only relevant local excerpts may be included in an inference prompt. Device actions and local identity never need a model.",
                    checked = settings.useSavedContext,
                    onChecked = { checked -> update { it.copy(useSavedContext = checked) } }
                )
            }
            item {
                SettingsSwitch(
                    title = "Voice features",
                    detail = "Microphone input is off until enabled here and started by you. TTS uses only an installed offline voice. No audio is saved or sent to a cloud service.",
                    checked = settings.speechEnabled,
                    onChecked = { checked -> update { it.copy(speechEnabled = checked) } }
                )
            }
            item {
                SettingsCard("Offline speech recognizer", "Automatic prefers your imported Vosk model, then uses Android's on-device recognizer only if installed and available. Choosing either engine explicitly never falls back to the other or to a network service.") {
                    Box {
                        OutlinedButton(onClick = { speechBackendMenu = true }, modifier = Modifier.fillMaxWidth()) {
                            Text(speechBackends.firstOrNull { it.first == settings.speechBackend }?.second ?: speechBackends.first().second)
                        }
                        DropdownMenu(expanded = speechBackendMenu, onDismissRequest = { speechBackendMenu = false }) {
                            speechBackends.forEach { (key, label) ->
                                DropdownMenuItem(text = { Text(label) }, onClick = {
                                    speechBackendMenu = false
                                    update { it.copy(speechBackend = key) }
                                })
                            }
                        }
                    }
                    Text("Vosk is fully offline after you import a compatible model ZIP. Android recognition requires Android 12+ and an installed on-device language pack; the setting does not guarantee availability.", color = Muted, fontSize = 11.sp, lineHeight = 16.sp)
                    state.offlineSpeechModel?.let { model ->
                        Text("Imported local model: ${model.name} · ${formatBytes(model.sizeBytes)}", color = Mint, fontSize = 12.sp)
                    } ?: Text("No Vosk model imported. Vosk mode will ask you to import one; Automatic may use Android on-device recognition if available.", color = Muted, fontSize = 11.sp, lineHeight = 16.sp)
                    if (state.importingSpeechModel) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                            CircularProgressIndicator(Modifier.size(16.dp), color = Mint, strokeWidth = 2.dp)
                            Text("Extracted ${formatBytes(state.speechModelImportBytes)} · validating model layout…", color = Sky, fontSize = 11.sp, modifier = Modifier.weight(1f))
                            TextButton(onClick = viewModel::cancelOfflineSpeechModelImport) { Text("Cancel", color = Danger) }
                        }
                    } else if (state.deletingSpeechModel) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                            CircularProgressIndicator(Modifier.size(16.dp), color = Mint, strokeWidth = 2.dp)
                            Text("Removing the local Vosk model…", color = Sky, fontSize = 11.sp)
                        }
                    } else if (state.speechModelInUse) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                            CircularProgressIndicator(Modifier.size(16.dp), color = Mint, strokeWidth = 2.dp)
                            Text("Local Vosk recognition is still stopping. Wait before replacing or removing the model.", color = Sky, fontSize = 11.sp, lineHeight = 15.sp)
                        }
                    } else {
                        Button(onClick = onPickSpeechModel, enabled = canManageSpeechModel, modifier = Modifier.fillMaxWidth()) {
                            Text(if (state.offlineSpeechModel == null) "Import Vosk model ZIP" else "Replace Vosk model ZIP")
                        }
                        if (state.offlineSpeechModel != null) {
                            OutlinedButton(onClick = { confirmRemoveSpeechModel = true }, enabled = canManageSpeechModel, modifier = Modifier.fillMaxWidth()) {
                                Text("Remove local Vosk model", color = Danger)
                            }
                        }
                    }
                    Text("Import your own Vosk model archive from a local file. NOVA validates the ZIP paths, size limits and required model layout, then checks native compatibility when first used. No model is bundled or downloaded.", color = Muted, fontSize = 11.sp, lineHeight = 16.sp)
                }
            }
            item {
                SettingsCard("NOVA identity", "The assistant identity is local and independent of the imported model publisher.") {
                    Text("NOVA · SEED ZERO · personal offline AI assistant · Android · version 4.2.0", fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                    OutlinedTextField(
                        value = settings.ownerName,
                        onValueChange = { value -> update { it.copy(ownerName = value.take(80)) } },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("App creator / owner name") },
                        supportingText = { Text("Optional; used only in local identity answers.") }
                    )
                    Text("Application ID: com.seedzero.ai · Minimum Android: 9 (API 28) · ARM64 native inference.", color = Muted, fontSize = 11.sp, lineHeight = 16.sp)
                    Text("No Internet permission, account, analytics, ads, or Android cloud backup. Model files are not included. Android may still expose system UI for an action you confirm; protected settings remain under Android's control.", color = Muted, fontSize = 11.sp, lineHeight = 16.sp)
                    Text("This NOVA identity installs separately from the predecessor application ID com.seedzero.app; Android does not treat it as an in-place update.", color = Sky, fontSize = 11.sp, lineHeight = 16.sp)
                }
            }
        }
    }
    if (showAccessibilityDisclosure) {
        AlertDialog(
            onDismissRequest = { showAccessibilityDisclosure = false },
            title = { Text("Allow optional screen access?") },
            text = { Text("If you also enable NOVA in Android Accessibility settings, a reviewed command can read visible text from another app or click a matching visible label. Visible text may include sensitive information. NOVA ignores accessibility events and skips editable and password fields, but cannot guarantee all sensitive content is excluded. Extracted text appears on screen and is not saved to action history. Android grants broad screen access while the service is enabled. Revoke NOVA consent here at any time and disable the service in Android settings separately.") },
            confirmButton = { Button(onClick = { showAccessibilityDisclosure = false; viewModel.setAccessibilityConsent(true); viewModel.openAccessibilitySettings() }) { Text("Agree and open settings") } },
            dismissButton = { TextButton(onClick = { showAccessibilityDisclosure = false }) { Text("Not now") } },
            containerColor = PanelRaised
        )
    }
    if (confirmRemoveSpeechModel) {
        AlertDialog(
            onDismissRequest = { confirmRemoveSpeechModel = false },
            title = { Text("Remove local speech model?") },
            text = { Text("This deletes the imported Vosk model from NOVA's private storage. Conversations and other models are not changed.", color = Muted) },
            confirmButton = { Button(onClick = { confirmRemoveSpeechModel = false; viewModel.deleteOfflineSpeechModel() }, colors = ButtonDefaults.buttonColors(containerColor = Danger)) { Text("Remove model") } },
            dismissButton = { TextButton(onClick = { confirmRemoveSpeechModel = false }) { Text("Cancel") } },
            containerColor = PanelRaised
        )
    }
}

@Composable
private fun ChipChoices(values: List<Int>, selected: Int, onSelect: (Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            values.take(3).forEach { value -> FilterChip(selected = selected == value, onClick = { onSelect(value) }, label = { Text("$value", fontSize = 11.sp) }) }
        }
        if (values.size > 3) Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            values.drop(3).forEach { value -> FilterChip(selected = selected == value, onClick = { onSelect(value) }, label = { Text(valueLabel(value), fontSize = 11.sp) }) }
        }
    }
}

@Composable
private fun SettingsCard(title: String, detail: String, content: @Composable () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(18.dp)) {
        Column(Modifier.fillMaxWidth().padding(15.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            Text(detail, color = Muted, fontSize = 11.sp, lineHeight = 16.sp)
            content()
        }
    }
}

@Composable
private fun SettingsSwitch(title: String, detail: String, checked: Boolean, onChecked: (Boolean) -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(18.dp)) {
        Row(Modifier.fillMaxWidth().padding(15.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                Text(detail, color = Muted, fontSize = 11.sp, lineHeight = 16.sp)
            }
            Switch(checked = checked, onCheckedChange = onChecked)
        }
    }
}

@Composable
private fun PageHeading(title: String, subtitle: String) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(title, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Text(subtitle, color = Muted, fontSize = 12.sp)
    }
}

@Composable
private fun DeviceFact(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
        Text(label, color = Muted, fontSize = 12.sp, modifier = Modifier.weight(0.85f))
        Text(value, fontSize = 12.sp, modifier = Modifier.weight(1.15f))
    }
}

@Composable
private fun StatusBanner(text: String, isError: Boolean, modifier: Modifier = Modifier) {
    val border = if (isError) Color(0xFF673338) else Color(0xFF28534D)
    val foreground = if (isError) Danger else Color(0xFFB6EDE0)
    Card(modifier = modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = if (isError) Color(0xFF261619) else Color(0xFF10221F)), border = BorderStroke(1.dp, border), shape = RoundedCornerShape(13.dp)) {
        Text(text, modifier = Modifier.padding(horizontal = 13.dp, vertical = 10.dp), color = foreground, fontSize = 12.sp, lineHeight = 17.sp)
    }
}

@Composable
private fun EmptyCard(title: String, detail: String) {
    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(17.dp)) {
        Column(Modifier.fillMaxWidth().padding(17.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            Text(detail, color = Muted, fontSize = 12.sp, lineHeight = 17.sp)
        }
    }
}

@Composable
private fun CardRow(onClick: () -> Unit, content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(16.dp), modifier = Modifier.clickableCompat(onClick)) {
        Row(Modifier.fillMaxWidth().padding(13.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), content = content)
    }
}

@Composable
private fun ConfirmDeleteDialog(title: String, detail: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(detail, color = Muted) },
        confirmButton = { Button(onClick = onConfirm, colors = ButtonDefaults.buttonColors(containerColor = Danger)) { Text("Delete") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        containerColor = PanelRaised
    )
}

@Composable
private fun NovaMark(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val center = this.center
        val radius = size.minDimension * 0.44f
        drawCircle(color = Color(0xFF173E37), radius = radius, center = center)
        drawCircle(color = Mint, radius = radius * 0.52f, center = center, style = androidx.compose.ui.graphics.drawscope.Stroke(width = size.minDimension * 0.065f))
        drawLine(color = Sky.copy(alpha = 0.75f), start = androidx.compose.ui.geometry.Offset(center.x - radius * 0.75f, center.y + radius * 0.58f), end = androidx.compose.ui.geometry.Offset(center.x + radius * 0.68f, center.y - radius * 0.62f), strokeWidth = size.minDimension * 0.055f, cap = StrokeCap.Round)
        drawCircle(color = Color.White, radius = radius * 0.14f, center = androidx.compose.ui.geometry.Offset(center.x + radius * 0.68f, center.y - radius * 0.62f))
    }
}

@Composable
private fun StatusDot(color: Color) {
    Box(Modifier.size(8.dp).clip(CircleShape).background(color))
}

private fun Modifier.clickableCompat(onClick: () -> Unit): Modifier = this.clickable(onClick = onClick)

private fun formatBytes(bytes: Long): String {
    if (bytes < 0) return "Unavailable"
    if (bytes < 1_024) return "$bytes B"
    val units = arrayOf("KB", "MB", "GB", "TB")
    var size = bytes.toDouble()
    var index = -1
    while (size >= 1_024 && index < units.lastIndex) { size /= 1_024.0; index++ }
    return "%.1f %s".format(Locale.ROOT, size, units[index])
}

private fun formatDate(millis: Long): String = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(millis))

private fun valueLabel(value: Int): String = if (value >= 1_024) {
    val kilobytes = value / 1_024.0
    if (value % 1_024 == 0) "${value / 1_024}K" else "%.1fK".format(Locale.ROOT, kilobytes)
} else value.toString()

@file:OptIn(
    androidx.compose.foundation.ExperimentalFoundationApi::class,
    androidx.compose.material3.ExperimentalMaterial3Api::class,
)

package ai.quenderin.app.ui
import androidx.compose.ui.res.stringResource
import ai.quenderin.app.R

import ai.quenderin.app.contentreport.ReportSource
import ai.quenderin.app.AgentHandoff
import ai.quenderin.core.ActionIntent
import ai.quenderin.core.AttachedDocument
import ai.quenderin.core.ChatMessage
import ai.quenderin.core.ChatStarter
import ai.quenderin.core.ChatStarters
import ai.quenderin.core.ConversationExporter
import ai.quenderin.core.ChatModel
import ai.quenderin.core.ConversationCoordinator
import ai.quenderin.core.DocumentTextExtractor
import ai.quenderin.core.FileModelStorage
import ai.quenderin.core.InferenceEngine
import ai.quenderin.core.ModelEntry
import ai.quenderin.core.ModelManager
import ai.quenderin.core.ModelRouter
import ai.quenderin.core.Quantization
import ai.quenderin.core.Role
import ai.quenderin.core.RouteDecision
import ai.quenderin.core.SupportContact
import ai.quenderin.core.VoiceDraft
import ai.quenderin.core.isFlagged
import java.io.File
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive

/**
 * The chat surface. A polished, cohesive layout (avatar top bar with a live status line, message
 * bubbles with speaker-side tails, a typing indicator, and a pill composer) built on the shared
 * [QuenderinTheme] design tokens. Maps the pure [ChatModel] listener into Compose state and runs the
 * blocking [InferenceEngine.complete] off the main thread. Twin of iOS `ChatView`.
 */
@Composable
fun ChatScreen(
    coordinator: ConversationCoordinator,
    model: ModelEntry,
    onBack: () -> Unit,
    onSelectModel: (ModelEntry) -> Unit = {},
    deepThinking: Boolean = false,
    onDeepThinkingChange: (Boolean) -> Unit = {},
    /** Switch to the Agent tab after a chat→agent handoff (twin of iOS AgentHandoff shell). */
    onOpenAgent: () -> Unit = {},
    automaticEnabled: Boolean = false,
    automaticDescription: () -> String = { "Estimated speed · current local model" },
    modelPreparationMessage: String? = null,
    captureLocalTurnIntent: () -> ai.quenderin.core.LocalTurnIntent = { ai.quenderin.core.LocalTurnIntent(0, null, true) },
    prepareAutomaticTurn: (ai.quenderin.core.AutomaticChatRequest, Boolean, Boolean, String?, ai.quenderin.core.LocalTurnIntent, () -> Boolean) -> ai.quenderin.core.PreparedLocalTurn? = { _, _, _, _, _, _ -> ai.quenderin.core.PreparedLocalTurn(model) { true } },
    suspendForSpecialist: () -> ai.quenderin.core.SpecialistInferenceLease = { error("The app has not supplied exclusive specialist engine coordination.") },
) {
    SideEffect { ai.quenderin.app.voice.SpeechModelRuntime.leaseProvider = suspendForSpecialist }
    val scope = rememberCoroutineScope()
    val chat = coordinator.chat
    // The conversation list (ChatTab) owns the coordinator and its `summaries`; this screen only
    // renders the OPEN conversation, so it just tracks its messages.
    var messages by remember { mutableStateOf(chat.messages) }
    var draftOwner by remember { mutableStateOf(coordinator.currentId) }
    var input by remember(draftOwner) { mutableStateOf(coordinator.draft(draftOwner).text) }
    var busy by remember { mutableStateOf(false) }
    var genPhase by remember { mutableStateOf(ai.quenderin.core.GenerationPhase.IDLE) }
    var isThinking by remember { mutableStateOf(chat.isThinking) }
    // The in-flight generation coroutine, so Stop can cancel it (and the coordinator can join it on a
    // conversation switch). Held across recompositions.
    var sendJob by remember { mutableStateOf<Job?>(null) }
    // Tapping the top-bar name/avatar opens the model "profile" sheet; from there the user can open
    // the model picker to switch models (same picker Settings uses).
    var showProfile by remember { mutableStateOf(false) }
    var showThisChat by remember { mutableStateOf(false) }
    var showPicker by remember { mutableStateOf(false) }
    // A failed generation must be VISIBLE, not silently swallowed: a swallowed throw (engine not
    // loaded, native decode error) looks identical to "the app is ignoring me". Surface + log it.
    var sendError by remember(draftOwner) { mutableStateOf<String?>(null) }
    // Queued attachments for the next send — extracted at pick time (twin of iOS ChatView).
    var pendingDocuments by remember(draftOwner) { mutableStateOf(coordinator.draft(draftOwner).documents) }
    var attachmentNotice by remember(draftOwner) { mutableStateOf<String?>(null) }
    // Save edits as they happen. Navigation must never write a composer that still displays
    // a turn the generation worker has already admitted.
    fun editDraft(text: String) {
        input = text
        coordinator.saveDraft(draftOwner, text, pendingDocuments)
    }
    // Router suggestion for the drafted FIRST message (twin of iOS ChatView.routeSuggestion).
    var routeSuggestionDismissed by remember { mutableStateOf(false) }
    // Sticky computer-task handoff target (twin of iOS agentSuggestion).
    var agentSuggestion by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("quenderin", android.content.Context.MODE_PRIVATE) }
    val suggestBestModel = prefs.getBoolean("suggestBestModel", true)
    val modelsDir = remember { File(context.filesDir, "models") }
    val installedModels = remember(model.id) {
        ModelManager(FileModelStorage(modelsDir), initialActiveModelId = model.id)
            .installed()
            .map { it.model }
    }
    val (totalRamGb, freeRamGb) = remember {
        val am = context.getSystemService(android.content.Context.ACTIVITY_SERVICE) as android.app.ActivityManager
        val mi = android.app.ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val gb = 1_073_741_824.0
        (mi.totalMem / gb) to (mi.availMem / gb)
    }
    val routeSuggestion: Pair<RouteDecision, ModelEntry>? = remember(
        input, messages.isEmpty(), model.id, routeSuggestionDismissed, suggestBestModel, automaticEnabled, installedModels,
    ) {
        if (automaticEnabled || !suggestBestModel || routeSuggestionDismissed || !messages.isEmpty()) return@remember null
        if (input.trim().length < 12 || installedModels.size <= 1) return@remember null
        val decision = ModelRouter.route(
            input, installedModels, totalRamGb, freeRamGb,
            java.util.Locale.getDefault().language,
        ) ?: return@remember null
        if (decision.modelId == model.id) return@remember null
        val entry = installedModels.firstOrNull { it.id == decision.modelId } ?: return@remember null
        decision to entry
    }
    // TODO(vision-in-chat): When ai.quenderin.core.FeatureFlags.visionInChatAvailable(...) becomes
    // true after physical Galaxy S23 full-weight verification (see docs/VISION_IN_CHAT.md), route
    // attached still images + prompts through VisionController / VisionEngine with memory gating
    // and the exclusive specialist lease. Disabled today; keep existing document picker behavior.
    val pickDocument = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val attachmentOwner = draftOwner
        scope.launch(Dispatchers.IO) {
            val name = runCatching {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
            }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/') ?: "attachment.txt"
            val bytes = runCatching {
                context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            }.getOrNull()
            val result = if (bytes == null) {
                DocumentTextExtractor.Extraction.Rejected("Couldn't open \"$name\".")
            } else {
                DocumentTextExtractor.extract(name, bytes)
            }
            withContext(Dispatchers.Main.immediate) {
                when (result) {
                    is DocumentTextExtractor.Extraction.Document -> {
                        val nextDocuments = coordinator.appendDraftDocument(attachmentOwner, result.document)
                        if (attachmentOwner == coordinator.currentId) { pendingDocuments = nextDocuments; attachmentNotice = null }
                    }
                    is DocumentTextExtractor.Extraction.Rejected -> {
                        if (attachmentOwner == coordinator.currentId) attachmentNotice = result.reason
                    }
                }
            }
        }
    }
    LaunchedEffect(coordinator.currentId, model.id) {
        val roles = JobPrefs.book(context).roles(coordinator.currentId ?: "new", model.id)
        ai.quenderin.core.RoleSeat.selectChecker(roles.checkerModelId)
        if (!ai.quenderin.core.RoleSeat.perceptionOpen) {
            ai.quenderin.core.RoleSeat.perceptionModelId = roles.perceptionModelId
        }
        JobPrefs.setCurrent(context, coordinator.currentId ?: "new")
        JobPrefs.rememberNotes(context, coordinator.chat.guidance.noteCount())
    }
    LaunchedEffect(coordinator) {
        messages = chat.messages
        draftOwner = coordinator.currentId
        genPhase = chat.generationPhase
        isThinking = chat.isThinking
        // chat.send() runs on Dispatchers.IO (below), so its onChange fires from a background thread —
        // writing Compose state (`messages`) off the main thread is a threading violation (Q-228). Marshal
        // every emit onto the main dispatcher. Main.immediate keeps same-thread emits (the settle, which
        // can land on main) synchronous instead of posting an extra frame.
        chat.onChange = {}
        chat.onRevisionChange = { revision, next ->
            scope.launch(Dispatchers.Main.immediate) { if (chat.isRevisionCurrent(revision)) { messages = next; draftOwner = coordinator.currentId } }
        }
        chat.onPhaseChange = {}
        chat.onRevisionPhaseChange = { revision, phase ->
            scope.launch(Dispatchers.Main.immediate) { if (chat.isRevisionCurrent(revision)) genPhase = phase }
        }
        chat.onRevisionThinkingChange = { revision, thinking ->
            scope.launch(Dispatchers.Main.immediate) { if (chat.isRevisionCurrent(revision)) isThinking = thinking }
        }
    }
    val listState = rememberLazyListState()
    val isNearBottom by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val total = info.totalItemsCount
            if (total == 0) true
            else {
                val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: 0
                lastVisible >= total - 2
            }
        }
    }
    var stickToBottom by remember(draftOwner) { mutableStateOf(true) }
    LaunchedEffect(listState.isScrollInProgress, isNearBottom) {
        if (listState.isScrollInProgress) {
            stickToBottom = isNearBottom
        } else if (isNearBottom) {
            stickToBottom = true
        }
    }
    // Follow new messages and streaming tokens ONLY while pinned to the bottom, so scrolling up
    // to read an earlier paragraph during generation never yanks the reader back down.
    LaunchedEffect(messages.size, busy) {
        val total = messages.size + if (busy) 1 else 0
        if (total > 0 && stickToBottom) listState.animateScrollToItem(total - 1)
    }
    LaunchedEffect(messages.lastOrNull()?.text?.length ?: 0, messages.lastOrNull()?.thinking?.length ?: 0) {
        val total = messages.size + if (busy) 1 else 0
        if (total > 0 && stickToBottom && !listState.isScrollInProgress) {
            listState.scrollToItem(total - 1)
        }
    }

    // imePadding() lifts the whole chat (and its composer) above the soft keyboard. Needed because
    // targetSdk 35 forces edge-to-edge on Android 15+, which makes the manifest's `adjustResize` a no-op —
    // without this the keyboard draws OVER the input field and you can't see what you're typing.
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).imePadding()) {
        // Hoisted: the onShare lambda below is a non-composable event handler.
        val shareTitle = stringResource(R.string.chat_share_conversation)
        val shareSubject = stringResource(R.string.chat_share_subject)
        val conversationTitle = messages.firstOrNull { it.role == Role.USER }?.text
        ChatTopBar(
            model = model,
            conversationTitle = conversationTitle,
            hasMessages = messages.isNotEmpty(),
            onBack = { chat.invalidatePreparedTurns(); onBack() },
            onTitleClick = { showProfile = true },
            onNew = {
                val previousOwner = draftOwner
                // New chat abandons an in-flight reply before startNew persists the old transcript;
                // it is not an explicit Stop, so a half-streamed answer is never saved as finished.
                sendJob?.cancel(); coordinator.startNew()
                if (previousOwner == coordinator.currentId) {
                    val draft = coordinator.draft(previousOwner); input = draft.text; pendingDocuments = draft.documents
                }
                draftOwner = coordinator.currentId
            },
            onThisChat = { showThisChat = true },
            onShare = {
                val md = ConversationExporter.markdown(messages, model.label)
                val share = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, shareSubject)
                    putExtra(Intent.EXTRA_TEXT, md)
                }
                runCatching { context.startActivity(Intent.createChooser(share, shareTitle)) }
            },
        )
        if (automaticEnabled) Text(automaticDescription(), style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        if (modelPreparationMessage != null) Text(modelPreparationMessage, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))

        // Shared by composer Send, starters and Continue. Continue retains any unrelated composer draft.
        fun sendCurrent(textOverride: String? = null, useDraft: Boolean = true) {
            val text = (textOverride ?: input).trim()
            val docs = if (useDraft) pendingDocuments else emptyList()
            if (text.isEmpty() && docs.isEmpty()) return
            if (busy) return
            // Computer task → educate + handoff button. Do NOT call the model (it only produces
            // "I cannot fulfill…" walls). Twin of iOS ChatView.send ActionIntent short-circuit.
            if (text.isNotEmpty() && ActionIntent.looksLikeComputerTask(text)) {
                if (useDraft) {
                    input = ""; pendingDocuments = emptyList(); attachmentNotice = null; routeSuggestionDismissed = false
                    coordinator.saveDraft(draftOwner, "", emptyList())
                }
                agentSuggestion = text
                chat.recordGuidedTurn(
                    userText = text,
                    documents = docs,
                    assistantText = ActionIntent.guidedAssistantReply(
                        java.util.Locale.getDefault().language,
                    ),
                )
                messages = chat.messages
                scope.launch { coordinator.persist() }
                return
            }
            agentSuggestion = null
            stickToBottom = true
            val intent = captureLocalTurnIntent()
            if (!intent.ready) { sendError = "Confirming the requested local model. Your draft is kept."; return }
            busy = true
            sendError = null
            val conversationID = coordinator.currentId
            val lifecycleRevision = coordinator.lifecycleRevision
            val firstTurn = !coordinator.hasOrdinaryTurn
            val messageCountBeforeSend = chat.messages.size
            val request = ai.quenderin.core.AutomaticChatRequest(text, docs, chat.messages)
            if (useDraft) coordinator.saveDraft(conversationID, input, docs)
            val admission = chat.captureTurnAdmission {
                captureLocalTurnIntent() == intent && coordinator.currentId == conversationID && coordinator.lifecycleRevision == lifecycleRevision
            }
            sendJob = scope.launch {
                val myJob = checkNotNull(currentCoroutineContext()[Job])
                try {
                    val prepared = withContext(Dispatchers.IO) {
                        prepareAutomaticTurn(request, firstTurn, docs.isNotEmpty(), coordinator.pinnedLocalModelID, intent) {
                            myJob.isActive && coordinator.currentId == conversationID && coordinator.lifecycleRevision == lifecycleRevision
                        }
                    } ?: throw ai.quenderin.core.EngineNotLoadedException()
                    if (!prepared.accepts() || coordinator.lifecycleRevision != lifecycleRevision) throw ai.quenderin.core.AutomaticSelectionChangedException()
                    withContext(Dispatchers.IO) { chat.withSelectedModel(prepared.model.id) {
                        if (!prepared.accepts() || coordinator.lifecycleRevision != lifecycleRevision) throw ai.quenderin.core.AutomaticSelectionChangedException()
                        check(!automaticEnabled || chat.pendingChatFits(prepared.model, request)) { "This pending turn does not fit the selected model's actual context. Your draft is kept." }
                        chat.send(text, docs, prepared.model, admission = admission, isCancelled = { !myJob.isActive }, onAdmitted = {
                            if (useDraft) {
                                coordinator.consumeDraft(conversationID, docs)
                                scope.launch {
                                    if (sendJob == myJob && coordinator.currentId == conversationID &&
                                        coordinator.lifecycleRevision == lifecycleRevision) {
                                        val draft = coordinator.draft(conversationID)
                                        input = draft.text
                                        pendingDocuments = draft.documents
                                        attachmentNotice = null
                                        routeSuggestionDismissed = false
                                    }
                                }
                            }
                            coordinator.recordLocalAdmission(prepared.model.id, automaticEnabled, conversationID)
                        })
                    } }
                    chat.preparationError?.let { reason ->
                        if (sendJob == myJob) sendError = reason
                    }
                } catch (t: Throwable) {
                    if (t is kotlinx.coroutines.CancellationException) {
                        if (useDraft && sendJob == myJob) coordinator.draftAfterCancelledAdmission(conversationID, lifecycleRevision, messageCountBeforeSend)?.let {
                            input = it.text; pendingDocuments = it.documents
                        }
                        throw t
                    }
                    Log.e("Quenderin", "chat.send failed", t)
                    if (sendJob == myJob) sendError = t.message?.takeIf { it.isNotBlank() }
                        ?: "${t.javaClass.simpleName}: generation failed"
                } finally {
                    withContext(kotlinx.coroutines.NonCancellable) {
                        coordinator.finishOwnedSend(conversationID, lifecycleRevision, { sendJob == myJob }) {
                            busy = false; sendJob = null
                        }
                    }
                }
            }
        }

        fun runWithAgent(goal: String) {
            agentSuggestion = null
            AgentHandoff.send(goal)
            onOpenAgent()
        }

        if (messages.isEmpty() && !busy) {
            EmptyState(
                model = model,
                modifier = Modifier.weight(1f),
                onThisChat = { showThisChat = true },
                onChooseModel = { showPicker = true },
                onStarter = { starter ->
                    // Paste-ready prompts end with ":\n\n" — fill composer. Others send now.
                    if (starter.prompt.endsWith(":\n\n") || starter.prompt.endsWith(":\n")) {
                        editDraft(starter.prompt)
                    } else {
                        sendCurrent(starter.prompt)
                    }
                },
            )
        } else {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
                ) {
                    // Key by the message's stable id (preserved across streaming copies): an append gets
                    // a fresh key (animates in), streaming keeps the last row's key put (no per-token
                    // re-animation), and a future delete/reorder still identifies each surviving row.
                    itemsIndexed(messages, key = { _, msg -> msg.id }) { index, msg ->
                        Box(Modifier.animateItem(
                            placementSpec = spring(stiffness = Spring.StiffnessMediumLow,
                                                   dampingRatio = Spring.DampingRatioNoBouncy))) {
                            Column {
                                val prev = messages.getOrNull(index - 1)
                                val isStreamingThis = busy && index == messages.lastIndex && msg.role == Role.ASSISTANT
                                val regeneratePrompt = if (!busy && msg.role == Role.ASSISTANT && prev?.role == Role.USER && prev.text.isNotBlank()) {
                                    prev.text
                                } else null
                                MessageBubble(
                                    msg = msg,
                                    modelLabel = model.label,
                                    isStreaming = isStreamingThis,
                                    onRegenerate = regeneratePrompt?.let { promptText ->
                                        { sendCurrent(promptText, useDraft = false) }
                                    },
                                    onShare = { replyText ->
                                        val share = Intent(Intent.ACTION_SEND).apply {
                                            type = "text/plain"
                                            putExtra(Intent.EXTRA_TEXT, replyText)
                                        }
                                        runCatching { context.startActivity(Intent.createChooser(share, shareTitle)) }
                                    },
                                )
                                // In-transcript handoff under the guided assistant bubble (iOS twin).
                                if (msg.role == Role.ASSISTANT &&
                                    prev?.role == Role.USER &&
                                    ActionIntent.looksLikeComputerTask(prev.text)
                                ) {
                                    AgentHandoffChip(
                                        onRun = { runWithAgent(prev.text) },
                                        onDismiss = null,
                                    )
                                }
                            }
                        }
                    }
                    if (busy) item(key = "typing-indicator") { TypingBubble(phase = genPhase, isThinking = isThinking) }
                }
                androidx.compose.animation.AnimatedVisibility(
                    visible = !isNearBottom && messages.isNotEmpty(),
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 12.dp),
                ) {
                    Surface(
                        onClick = {
                            stickToBottom = true
                            val total = messages.size + if (busy) 1 else 0
                            if (total > 0) scope.launch { listState.animateScrollToItem(total - 1) }
                        },
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        shadowElevation = 2.dp,
                        modifier = Modifier.size(40.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.Filled.KeyboardArrowDown,
                                contentDescription = stringResource(R.string.action_continue),
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                }
            }
        }

        // A failed generation is shown here instead of being silently dropped — Retry re-sends.
        sendError?.let { err ->
            val errorDesc = stringResource(R.string.chat_generation_error_a11y, err)
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    "⚠️ " + stringResource(R.string.chat_generation_error, err),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier
                        .weight(1f)
                        .semantics { contentDescription = errorDesc },
                )
                TextButton(
                    onClick = {
                        // Put the last user line back in the composer (don't re-append a duplicate
                        // user turn via sendCurrent — chat.send always appends).
                        val lastUser = messages.lastOrNull { it.role == Role.USER }?.text
                        sendError = null
                        if (!lastUser.isNullOrBlank()) editDraft(lastUser)
                    },
                    enabled = !busy,
                ) {
                    Text(stringResource(R.string.chat_retry))
                }
            }
        }

        if (!ai.quenderin.core.LlamaEngine.NATIVE_AVAILABLE) {
            Text(
                stringResource(R.string.chat_demo_mode),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 2.dp)
                    .semantics {
                        contentDescription = "Demo mode. Replies are canned until native llama is linked."
                    },
            )
        }

        // Router suggestion while drafting the FIRST message — never a silent switch (iOS twin).
        routeSuggestion?.let { (decision, entry) ->
            RouteSuggestionChip(
                reason = decision.reason,
                onSwitch = {
                    routeSuggestionDismissed = true
                    onSelectModel(entry)
                },
                onDismiss = { routeSuggestionDismissed = true },
            )
        }

        // Sticky computer-task handoff above the composer (iOS twin).
        agentSuggestion?.let { goal ->
            AgentHandoffChip(
                onRun = { runWithAgent(goal) },
                onDismiss = { agentSuggestion = null },
            )
        }

        // Token-cap mid-sentence → Continue chip (KNOWN_FAILURE_MODES). Mirrors iOS ChatView.
        if (chat.lastHitTokenCap && !busy) {
            // Hoisted: stringResource() can't be called inside the non-composable semantics{} lambda.
            val continueDesc = stringResource(R.string.chat_continue_generating)
            TextButton(
                onClick = { sendCurrent(ai.quenderin.core.ChatUserFacing.continueCue(java.util.Locale.getDefault().language), useDraft = false) },
                modifier = Modifier
                    .padding(horizontal = 16.dp, vertical = 2.dp)
                    .semantics { contentDescription = continueDesc },
            ) {
                Text(stringResource(R.string.action_continue), style = MaterialTheme.typography.labelLarge)
            }
        }

        // Pending attach chips + rejection notice (before send) — twin of iOS ChatView.
        if (pendingDocuments.isNotEmpty() || attachmentNotice != null) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                pendingDocuments.forEach { doc ->
                    val removeDesc = stringResource(R.string.chat_remove_named, doc.name)
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = QuenderinShapes.pill,
                    ) {
                        Row(
                            Modifier.padding(start = 10.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                doc.name,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                            TextButton(
                                onClick = {
                                    pendingDocuments = coordinator.removeDraftDocument(draftOwner, doc.name)
                                },
                                modifier = Modifier.semantics { contentDescription = removeDesc },
                            ) {
                                Text(stringResource(R.string.action_remove), style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
                attachmentNotice?.let { notice ->
                    Text(notice, style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error)
                }
            }
        }

        val voiceOwner = draftOwner
        Composer(
            input = input,
            busy = busy,
            voiceOwner = voiceOwner,
            deepThinking = deepThinking,
            onDeepThinkingChange = onDeepThinkingChange,
            canSendWithAttachments = pendingDocuments.isNotEmpty(),
            onInput = { editDraft(it) },
            onVoiceTranscript = { text ->
                if (!busy && voiceOwner == draftOwner && voiceOwner == coordinator.currentId) {
                    val next = VoiceDraft.append(input, text)
                    input = next
                    coordinator.saveDraft(voiceOwner, next, pendingDocuments)
                }
            },
            // image/* is intentional: picker accepts photos so DocumentTextExtractor can refuse
            // with an honest vision-not-yet message (not a silent "file type not supported" from SAF).
            onAttach = {
                pickDocument.launch(
                    arrayOf("text/*", "application/json", "application/pdf", "application/*", "image/*"),
                )
            },
            onSend = { sendCurrent() },
            onStop = {
                // Real stop: end the native decode now (not one token late / dead during prefill) and
                // cancel the coroutine so its blocking send unwinds. This is the EXPLICIT-Stop path,
                // so the streamed partial stays AND remains persistable (unlike navigation, which
                // abandons and removes it). (Q-005)
                chat.stopGenerating()
                sendJob?.cancel()
            },
        )
        Text(
            stringResource(R.string.ai_disclaimer),
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, lineHeight = 14.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 6.dp),
        )
    }

    if (showProfile) {
        ModalBottomSheet(onDismissRequest = { showProfile = false }) {
            ModelProfileSheet(
                model = model,
                deepThinking = deepThinking,
                onDeepThinkingChange = onDeepThinkingChange,
                onChangeModel = { showProfile = false; showPicker = true },
            )
        }
    }

    if (showThisChat) {
        ModalBottomSheet(onDismissRequest = { showThisChat = false }) {
            OnDeviceCard(
                conversationId = coordinator.currentId ?: "new",
                chatModel = model,
                guidanceNotes = coordinator.chat.guidance.noteCount(),
                skillCount = ai.quenderin.app.PrefsSkillMemoryStore(context).count(),
                onSelectChat = onSelectModel,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
    }

    if (showPicker) {
        ModalBottomSheet(onDismissRequest = { showPicker = false }) {
            ModelPickerSheet(
                currentModelId = model.id,
                onSelect = { picked ->
                    showPicker = false
                    onSelectModel(picked)
                },
            )
        }
    }
}

// ── Top bar: ChatGPT-style header — back, tappable model pill, one-tap New Chat + overflow ──
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChatTopBar(
    model: ModelEntry,
    conversationTitle: String?,
    hasMessages: Boolean,
    onBack: () -> Unit,
    onTitleClick: () -> Unit,
    onNew: () -> Unit,
    onThisChat: () -> Unit,
    onShare: () -> Unit,
) {
    Column {
        TopAppBar(
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.chat_back_to_conversations),
                        tint = MaterialTheme.colorScheme.onSurface,
                    )
                }
            },
            title = {
                val aboutModel = stringResource(R.string.chat_about_model, model.label)
                Surface(
                    onClick = onTitleClick,
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .heightIn(min = 38.dp)
                        .semantics { contentDescription = aboutModel },
                ) {
                    Row(
                        Modifier.padding(start = 8.dp, end = 10.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ModelAvatar(size = 22.dp)
                        Text(
                            text = model.label,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = 180.dp),
                        )
                        Icon(
                            Icons.Filled.KeyboardArrowDown,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            },
            actions = {
                if (hasMessages) {
                    IconButton(onClick = onNew) {
                        Icon(
                            Icons.Filled.Edit,
                            contentDescription = stringResource(R.string.chat_new),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                var menuOpen by remember { mutableStateOf(false) }
                Box {
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(
                            Icons.Filled.MoreVert,
                            contentDescription = stringResource(R.string.chat_more_options),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.chat_new_conversation)) }, onClick = { menuOpen = false; onNew() })
                        DropdownMenuItem(text = { Text(ai.quenderin.core.OnDeviceCopy.TITLE) }, onClick = { menuOpen = false; onThisChat() })
                        if (hasMessages) {
                            DropdownMenuItem(text = { Text(stringResource(R.string.action_share)) }, onClick = { menuOpen = false; onShare() })
                        }
                    }
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = MaterialTheme.colorScheme.background,
                scrolledContainerColor = MaterialTheme.colorScheme.background,
            ),
        )
        HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
    }
}

/** The model rendered as a chat "contact": the Quenderin mascot (the elf from the official app
 *  icon) clipped to a circle — twin of iOS `ModelAvatar`/`brandAvatar`. */
@Composable
internal fun ModelAvatar(size: androidx.compose.ui.unit.Dp) {
    Image(
        painter = painterResource(ai.quenderin.app.R.drawable.brand_avatar),
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = Modifier.size(size).clip(CircleShape),
    )
}

/** Chat→Agent handoff chip — twin of iOS `AgentHandoffCard`. */
@Composable
private fun AgentHandoffChip(
    onRun: () -> Unit,
    onDismiss: (() -> Unit)?,
) {
    val title = stringResource(R.string.chat_open_in_agent)
    val lead = stringResource(R.string.chat_cant_run_this)
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
        shape = RoundedCornerShape(999.dp),
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
    ) {
        Row(
            Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                lead,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = onRun) {
                Text(title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            }
            if (onDismiss != null) {
                TextButton(onClick = onDismiss) {
                    Text("✕", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

/** Router pick offered — never imposed. Twin of iOS `RouteSuggestionChip`. */
@Composable
private fun RouteSuggestionChip(
    reason: String,
    onSwitch: () -> Unit,
    onDismiss: () -> Unit,
) {
    val dismissLabel = stringResource(R.string.chat_dismiss_suggestion)
    val switchLabel = stringResource(R.string.chat_switch_model)
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(999.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 2.dp),
    ) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                reason,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                onClick = onSwitch,
                modifier = Modifier.semantics { contentDescription = switchLabel },
            ) {
                Text(switchLabel, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            }
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.semantics { contentDescription = dismissLabel },
            ) {
                Text("✕", style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

// ── Message rendering: ChatGPT-style right-aligned user pill & full-width editorial AI reply ──
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MessageBubble(
    msg: ChatMessage,
    modelLabel: String,
    isStreaming: Boolean = false,
    onRegenerate: (() -> Unit)? = null,
    onShare: ((String) -> Unit)? = null,
) {
    val mine = msg.role == Role.USER
    val colors = Quenderin.colors
    val context = LocalContext.current
    val canCopy = msg.text.isNotBlank() && !msg.isFlagged
    val copyLabel = stringResource(R.string.chat_copy)
    val copiedToast = stringResource(R.string.chat_copied)
    var menuOpen by remember { mutableStateOf(false) }
    fun copyText() {
        val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
            as? android.content.ClipboardManager
        cm?.setPrimaryClip(android.content.ClipData.newPlainText("message", msg.text))
        android.widget.Toast.makeText(context, copiedToast, android.widget.Toast.LENGTH_SHORT).show()
    }
    if (mine) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            Box {
                Surface(
                    color = colors.userBubble,
                    shape = RoundedCornerShape(22.dp),
                    modifier = Modifier
                        .widthIn(max = 310.dp)
                        .then(
                            if (canCopy)
                                Modifier
                                    .combinedClickable(
                                        onClick = {},
                                        onLongClick = { menuOpen = true },
                                    )
                                    .semantics {
                                        customActions = listOf(CustomAccessibilityAction(copyLabel) { copyText(); true })
                                    }
                            else Modifier,
                        ),
                ) {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                        if (msg.documents.isNotEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                msg.documents.forEach { doc ->
                                    Text(
                                        doc.name,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.userTimestamp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            if (msg.text.isNotBlank()) Spacer(Modifier.height(6.dp))
                        }
                        if (msg.text.isNotBlank()) {
                            Text(
                                text = msg.text,
                                color = colors.onUserBubble,
                                style = MaterialTheme.typography.bodyLarge,
                            )
                        } else if (msg.documents.isEmpty()) {
                            Text(
                                text = " ",
                                color = colors.onUserBubble,
                                style = MaterialTheme.typography.bodyLarge,
                            )
                        }
                    }
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    if (canCopy) {
                        DropdownMenuItem(
                            text = { Text(copyLabel) },
                            onClick = {
                                menuOpen = false
                                copyText()
                            },
                        )
                    }
                }
            }
        }
        return
    }

    // Assistant turn: full-width editorial typography directly on the canvas (no narrow bubble).
    Column(
        Modifier
            .fillMaxWidth()
            .then(if (msg.isFlagged) Modifier.semantics(mergeDescendants = true) {} else Modifier),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(bottom = 6.dp),
        ) {
            ModelAvatar(size = 24.dp)
            Text(
                text = modelLabel,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (msg.isFlagged) {
            Text(
                SupportContact.FLAGGED_OUTPUT_NOTICE,
                color = MaterialTheme.colorScheme.onBackground,
                style = MaterialTheme.typography.bodyLarge,
            )
        } else {
            val thinking = msg.thinking
            if (!thinking.isNullOrEmpty()) {
                var thinkingExpanded by remember(msg.id) { mutableStateOf(false) }
                Surface(
                    onClick = { thinkingExpanded = !thinkingExpanded },
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.padding(bottom = 8.dp),
                ) {
                    Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                        Text(
                            if (thinkingExpanded) "Hide thinking ▴" else "Thought process ▾",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (thinkingExpanded) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = thinking,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            if (msg.text.isNotEmpty() || thinking.isNullOrEmpty()) {
                val shown = ActionIntent.displayAssistantText(
                    msg.text,
                    java.util.Locale.getDefault().language,
                )
                AssistantResponseText(
                    text = shown,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        if (!isStreaming && msg.text.isNotBlank() && !msg.isFlagged) {
            val presented = ActionIntent.displayAssistantText(msg.text, java.util.Locale.getDefault().language)
            ResponseActions(
                text = presented,
                source = ReportSource.LOCAL_CHAT,
                modifier = Modifier.padding(top = 2.dp),
                onRegenerate = onRegenerate,
                onShare = onShare?.let { share -> { share(presented) } },
            )
        }
    }
}

/** Inline Grok-style thinking/writing indicator directly on the canvas. */
@Composable
private fun TypingBubble(
    phase: ai.quenderin.core.GenerationPhase = ai.quenderin.core.GenerationPhase.LOADING_PROMPT,
    isThinking: Boolean = false,
) {
    val t = rememberInfiniteTransition(label = "typing")
    var elapsedSec by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        elapsedSec = 0
        while (true) {
            delay(1_000)
            elapsedSec += 1
        }
    }
    val label = if (isThinking) {
        if (elapsedSec < 1) stringResource(R.string.chat_thinking)
        else stringResource(R.string.chat_thinking_elapsed, elapsedSec)
    } else {
        val base = when (phase) {
            ai.quenderin.core.GenerationPhase.WRITING -> stringResource(R.string.chat_writing)
            else -> stringResource(R.string.chat_loading_prompt)
        }
        if (elapsedSec < 1) "$base…" else stringResource(R.string.chat_phase_elapsed, base, elapsedSec)
    }
    val pulse by t.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(700), RepeatMode.Reverse),
        label = "pulse",
    )
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ModelAvatar(size = 24.dp)
        Box(
            Modifier
                .size(8.dp)
                .background(MaterialTheme.colorScheme.primary.copy(alpha = pulse), CircleShape),
        )
        Text(
            label,
            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun EmptyState(
    model: ModelEntry,
    modifier: Modifier,
    onThisChat: () -> Unit = {},
    onChooseModel: () -> Unit = {},
    onStarter: (ChatStarter) -> Unit = {},
) {
    Column(
        modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        ModelAvatar(size = 54.dp)
        Spacer(Modifier.height(14.dp))
        Text(
            stringResource(R.string.chat_empty_title, model.label),
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            stringResource(R.string.chat_empty_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.widthIn(max = 300.dp),
            textAlign = TextAlign.Center,
        )
        // Honest heads-up BEFORE the first disappointing answer (iOS EmptyChatState twin).
        val isLowQuality = Quantization.info(model.quantization)?.quality == "Low"
        if (isLowQuality) {
            Spacer(Modifier.height(10.dp))
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.widthIn(max = 360.dp),
            ) {
                Text(
                    stringResource(R.string.chat_low_quality_heads_up),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
        }
        Spacer(Modifier.height(24.dp))
        val localeStarters = remember {
            ChatStarters.offlineChat(
                java.util.Locale.getDefault().language,
            )
        }
        Column(
            modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                stringResource(R.string.chat_try_one),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            localeStarters.forEach { starter ->
                val chipDesc = stringResource(R.string.chat_try_starter_a11y, starter.title)
                Surface(
                    onClick = { onStarter(starter) },
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics { contentDescription = chipDesc },
                ) {
                    Text(
                        starter.title,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                    )
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        // Compact entry points to OnDeviceCard and the Models & Muse picker without crowding the canvas.
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Surface(
                onClick = onThisChat,
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Text(
                    text = ai.quenderin.core.OnDeviceCopy.TITLE,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                )
            }
            Surface(
                onClick = onChooseModel,
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.10f),
                border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.30f)),
            ) {
                Text(
                    text = stringResource(R.string.chat_models_muse),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                )
            }
        }
    }
}

// ── Composer: unified Grok-style rounded container with input + Attach · Think · Voice · Send/Stop ──
@Composable
private fun Composer(
    input: String,
    busy: Boolean,
    voiceOwner: String?,
    deepThinking: Boolean = false,
    onDeepThinkingChange: (Boolean) -> Unit = {},
    canSendWithAttachments: Boolean = false,
    onInput: (String) -> Unit,
    onVoiceTranscript: (String) -> Unit,
    onAttach: () -> Unit = {},
    onSend: () -> Unit,
    onStop: () -> Unit,
) {
    val destinationActive = LocalDestinationActive.current
    val enabled = !busy && destinationActive
    val messageLabel = stringResource(R.string.chat_composer_placeholder)
    var voiceStatus by remember(voiceOwner) { mutableStateOf<String?>(null) }
    Column(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        voiceStatus?.let { VoiceStatusLine(it) }
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = RoundedCornerShape(24.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.fillMaxWidth()) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 6.dp),
                ) {
                    if (input.isEmpty()) {
                        Text(
                            messageLabel,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.clearAndSetSemantics {},
                        )
                    }
                    BasicTextField(
                        value = input,
                        onValueChange = onInput,
                        enabled = destinationActive,
                        maxLines = 6,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("chat.composer")
                            .semantics { contentDescription = messageLabel },
                    )
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = 8.dp, end = 8.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val attachDesc = stringResource(R.string.chat_attach_file)
                    IconButton(
                        onClick = onAttach,
                        enabled = enabled,
                        modifier = Modifier.size(44.dp),
                    ) {
                        Icon(
                            Icons.Filled.Add,
                            contentDescription = attachDesc,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    // Grok-style Think mode pill right inside the composer.
                    val thinkDesc = stringResource(
                        if (deepThinking) R.string.chat_think_on_a11y else R.string.chat_think_off_a11y,
                    )
                    Surface(
                        onClick = { if (enabled) onDeepThinkingChange(!deepThinking) },
                        enabled = enabled,
                        shape = CircleShape,
                        color = if (deepThinking) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                        else MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(
                            1.dp,
                            if (deepThinking) MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
                            else MaterialTheme.colorScheme.outlineVariant,
                        ),
                        modifier = Modifier
                            .heightIn(min = 34.dp)
                            .testTag("chat.think")
                            .semantics { contentDescription = thinkDesc },
                    ) {
                        Text(
                            text = stringResource(R.string.chat_think_chip),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = if (deepThinking) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        )
                    }
                    Spacer(Modifier.width(4.dp))
                    key(voiceOwner) {
                        VoiceComposerButton(
                            enabled = enabled,
                            onTranscript = onVoiceTranscript,
                            onStatus = { voiceStatus = it },
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    // While generating, the same circular button becomes Stop (cancels the reply).
                    // Geometry stays fixed (40dp circle inside 48dp accessible hit box) so state never shifts layout.
                    val canSend = enabled && (input.isNotBlank() || canSendWithAttachments)
                    val active = busy || canSend
                    val sendDesc = stringResource(R.string.chat_send)
                    val stopDesc = stringResource(R.string.chat_stop)
                    Box(
                        Modifier
                            .size(48.dp)
                            .testTag("chat.send")
                            .semantics { contentDescription = if (busy) stopDesc else sendDesc }
                            .combinedClickable(
                                enabled = active,
                                onClick = { if (busy) onStop() else onSend() },
                                onLongClick = {},
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            Modifier
                                .size(40.dp)
                                .background(
                                    if (active) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f),
                                    CircleShape,
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            val iconTint = if (active) MaterialTheme.colorScheme.onPrimary
                                else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                            if (busy) StopIcon(iconTint) else SendIcon(iconTint)
                        }
                    }
                }
            }
        }
    }
}

// ── Canvas icons (no icon-font dependency) ──
/** A rounded square — the universal "stop" glyph — shown on the action button while a reply generates. */
@Composable
private fun StopIcon(color: Color) {
    androidx.compose.foundation.Canvas(Modifier.size(18.dp)) {
        val s = size.minDimension
        drawRoundRect(
            color,
            topLeft = androidx.compose.ui.geometry.Offset((size.width - s) / 2f, (size.height - s) / 2f),
            size = androidx.compose.ui.geometry.Size(s, s),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(s * 0.18f),
        )
    }
}

@Composable
private fun SendIcon(color: Color) {
    androidx.compose.foundation.Canvas(Modifier.size(22.dp)) {
        val w = size.width; val h = size.height; val cx = w / 2f
        val sw = 2.4.dp.toPx()
        drawLine(color, androidx.compose.ui.geometry.Offset(cx, h * 0.80f), androidx.compose.ui.geometry.Offset(cx, h * 0.24f), sw, StrokeCap.Round)
        drawLine(color, androidx.compose.ui.geometry.Offset(cx, h * 0.22f), androidx.compose.ui.geometry.Offset(w * 0.28f, h * 0.48f), sw, StrokeCap.Round)
        drawLine(color, androidx.compose.ui.geometry.Offset(cx, h * 0.22f), androidx.compose.ui.geometry.Offset(w * 0.72f, h * 0.48f), sw, StrokeCap.Round)
    }
}

// (BackIcon/OverflowIcon Canvas hand-drawings removed — the top bar now uses the platform
// Material icons via TopAppBar, so the header reads as native Android chrome.)

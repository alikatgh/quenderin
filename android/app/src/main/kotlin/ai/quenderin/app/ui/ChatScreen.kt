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
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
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
) {
    val scope = rememberCoroutineScope()
    val chat = coordinator.chat
    // The conversation list (ChatTab) owns the coordinator and its `summaries`; this screen only
    // renders the OPEN conversation, so it just tracks its messages.
    var messages by remember { mutableStateOf(chat.messages) }
    var draftOwner by remember { mutableStateOf(coordinator.currentId) }
    var input by remember(draftOwner) { mutableStateOf(coordinator.draft(draftOwner).text) }
    var busy by remember { mutableStateOf(false) }
    var genPhase by remember { mutableStateOf(ai.quenderin.core.GenerationPhase.IDLE) }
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
    fun stashVisibleDraft() {
        // During the final admission hop, the visible composer may already be blank while the
        // unsent draft is still retained by its conversation. Do not replace it with that blank.
        if (!busy || input.isNotEmpty() || pendingDocuments.isNotEmpty()) coordinator.saveDraft(draftOwner, input, pendingDocuments)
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
        coordinator.saveDraft(attachmentOwner, input, pendingDocuments)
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
                        val draft = coordinator.draft(attachmentOwner)
                        val nextDocuments = draft.documents + result.document
                        coordinator.saveDraft(attachmentOwner, draft.text, nextDocuments)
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
    }
    val listState = rememberLazyListState()
    // Keep the newest message in view as the transcript grows AND as a reply streams in. Key on the last
    // message's LENGTH too: a streaming reply replaces the last message token-by-token, so messages.size
    // never changes — a size-only key would never re-fire and the growing bubble scrolls off the bottom.
    // The scroll target accounts for the always-present DayDivider at LazyColumn index 0 (line ~164), so
    // the last item index is messages.size + (busy?1:0); the old count-1 stopped one row short.
    LaunchedEffect(messages.size, messages.lastOrNull()?.text?.length ?: 0, messages.lastOrNull()?.thinking?.length ?: 0, busy) {
        val lastIndex = messages.size + if (busy) 1 else 0
        if (lastIndex > 0) listState.animateScrollToItem(lastIndex)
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
            onBack = { stashVisibleDraft(); chat.invalidatePreparedTurns(); onBack() },
            onTitleClick = { showProfile = true },
            onNew = {
                stashVisibleDraft()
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
            val intent = captureLocalTurnIntent()
            if (!intent.ready) { sendError = "Confirming the requested local model. Your draft is kept."; return }
            busy = true
            sendError = null
            val conversationID = coordinator.currentId
            val lifecycleRevision = coordinator.lifecycleRevision
            val firstTurn = !coordinator.hasOrdinaryTurn
            val messageCountBeforeSend = chat.messages.size
            val request = ai.quenderin.core.AutomaticChatRequest(text, docs, chat.messages)
            if (useDraft) coordinator.saveDraft(conversationID, text, docs)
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
                    if (useDraft) { input = ""; pendingDocuments = emptyList(); attachmentNotice = null; routeSuggestionDismissed = false }
                    withContext(Dispatchers.IO) { chat.withSelectedModel(prepared.model.id) {
                        if (!prepared.accepts() || coordinator.lifecycleRevision != lifecycleRevision) throw ai.quenderin.core.AutomaticSelectionChangedException()
                        check(!automaticEnabled || chat.pendingChatFits(prepared.model, request)) { "This pending turn does not fit the selected model's actual context. Your draft is kept." }
                        chat.send(text, docs, prepared.model, admission = admission, isCancelled = { !myJob.isActive }, onAdmitted = {
                            if (useDraft) coordinator.saveDraft(conversationID, "", emptyList())
                            coordinator.recordLocalAdmission(prepared.model.id, automaticEnabled, conversationID)
                        })
                    } }
                    chat.preparationError?.let { reason ->
                        if (sendJob == myJob) sendError = reason
                        if (useDraft && chat.messages.size == messageCountBeforeSend) {
                            input = text
                            pendingDocuments = docs
                            coordinator.saveDraft(conversationID, text, docs)
                        }
                    }
                } catch (t: Throwable) {
                    if (t is kotlinx.coroutines.CancellationException) {
                        if (useDraft && sendJob == myJob) coordinator.draftAfterCancelledAdmission(conversationID, lifecycleRevision, messageCountBeforeSend)?.let {
                            input = it.text; pendingDocuments = it.documents
                        }
                        throw t
                    }
                    if (sendJob == myJob && useDraft && coordinator.currentId == conversationID && coordinator.lifecycleRevision == lifecycleRevision &&
                        chat.messages.size == messageCountBeforeSend) { input = text; pendingDocuments = docs; coordinator.saveDraft(conversationID, text, docs) }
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
                conversationId = coordinator.currentId ?: "new",
                guidanceNotes = coordinator.chat.guidance.noteCount(),
                skillCount = ai.quenderin.app.PrefsSkillMemoryStore(context).count(),
                onSelectChat = onSelectModel,
                onStarter = { starter ->
                    // Paste-ready prompts end with ":\n\n" — fill composer. Others send now.
                    if (starter.prompt.endsWith(":\n\n") || starter.prompt.endsWith(":\n")) {
                        input = starter.prompt
                    } else {
                        sendCurrent(starter.prompt)
                    }
                },
            )
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 12.dp),
            ) {
                item { DayDivider(stringResource(R.string.chat_day_today)) }
                // Key by the message's stable id (preserved across streaming copies): an append gets
                // a fresh key (animates in), streaming keeps the last row's key put (no per-token
                // re-animation), and a future delete/reorder still identifies each surviving row —
                // unlike an index key, which would silently re-key everything after a mutation.
                itemsIndexed(messages, key = { _, msg -> msg.id }) { index, msg ->
                    Box(Modifier.animateItem(
                        placementSpec = spring(stiffness = Spring.StiffnessMediumLow,
                                               dampingRatio = Spring.DampingRatioLowBouncy))) {
                        Column {
                            MessageBubble(msg)
                            // In-transcript handoff under the guided assistant bubble (iOS twin).
                            val prev = messages.getOrNull(index - 1)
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
                if (busy) item { TypingBubble(phase = genPhase) }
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
                        if (!lastUser.isNullOrBlank()) input = lastUser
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

        Text(
            stringResource(R.string.ai_disclaimer),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        )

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
                                    pendingDocuments = pendingDocuments.filter { it.name != doc.name }
                                    coordinator.saveDraft(draftOwner, input, pendingDocuments)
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
            canSendWithAttachments = pendingDocuments.isNotEmpty(),
            onInput = { input = it; coordinator.saveDraft(draftOwner, it, pendingDocuments) },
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

// ── Top bar: Material 3 TopAppBar — avatar + name + live "on-device · private" status ──
// Standard platform chrome (ArrowBack, MoreVert, 48dp IconButtons); the WhatsApp-style tappable
// contact identity lives in the title slot. The container uses the warm `background` (not the cold
// pure-white `surface`) so the header flows from the status bar into the chat canvas as one warm
// field; a hairline below is the only separator (project rule: hairline borders, no shadows).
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
    val colors = Quenderin.colors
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
            // The avatar + name is a tappable "contact" that opens the model profile (like
            // tapping a chat's header in WhatsApp). Ripple + a11y label so it reads as a button.
            val aboutModel = stringResource(R.string.chat_about_model, model.label)
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.small)
                    .clickable(onClick = onTitleClick)
                    .semantics { contentDescription = aboutModel }
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ModelAvatar(size = 40.dp)
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(
                        model.label,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(7.dp).background(colors.status, CircleShape))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            ai.quenderin.core.LocalPace.statusLine(
                                conversationTitle,
                                stringResource(R.string.badge_on_device_private),
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.statusText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        },
        actions = {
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
            scrolledContainerColor = if (isSystemInDarkTheme()) MaterialTheme.colorScheme.background
                else TopAppBarDefaults.topAppBarColors().scrolledContainerColor,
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

// ── Message bubble with a speaker-side tail + flagged-output safeguard ──
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MessageBubble(msg: ChatMessage) {
    val mine = msg.role == Role.USER
    val colors = Quenderin.colors
    val context = androidx.compose.ui.platform.LocalContext.current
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
    Column(
        Modifier
            .fillMaxWidth()
            .then(if (msg.isFlagged) Modifier.semantics(mergeDescendants = true) {} else Modifier)
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start,
        ) {
            Box {
                Surface(
                    color = if (mine) colors.userBubble else colors.assistantBubble,
                    shape = if (mine) QuenderinShapes.userBubble else QuenderinShapes.assistantBubble,
                    modifier = Modifier
                        .widthIn(max = 300.dp)
                        .then(
                            if (canCopy)
                                Modifier
                                    .combinedClickable(
                                        onClick = {},
                                        onLongClick = { menuOpen = true },
                                    )
                                    .semantics {
                                        val actions = buildList {
                                            if (canCopy) {
                                                add(CustomAccessibilityAction(copyLabel) { copyText(); true })
                                            }
                                        }
                                        customActions = actions
                                    }
                            else Modifier,
                        ),
                ) {
                    Column(Modifier.padding(horizontal = 13.dp, vertical = 9.dp)) {
                        // Attached-document chips — what was attached (not the extracted body).
                        // Twin of iOS ChatBubble document labels. Geometry-stable capsules.
                        if (msg.documents.isNotEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                msg.documents.forEach { doc ->
                                    Text(
                                        doc.name,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (mine) colors.userTimestamp else colors.assistantTimestamp,
                                        maxLines = 1,
                                    )
                                }
                            }
                            if (msg.text.isNotBlank()) Spacer(Modifier.height(6.dp))
                        }
                        if (mine) {
                            // User text shown literally (empty when documents-only "summarize this").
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
                        } else if (msg.isFlagged) {
                            Text(
                                SupportContact.FLAGGED_OUTPUT_NOTICE,
                                color = colors.onAssistantBubble,
                                style = MaterialTheme.typography.bodyLarge,
                            )
                        } else {
                            val thinking = msg.thinking
                            if (!thinking.isNullOrEmpty()) {
                                var thinkingExpanded by remember(msg.id) { mutableStateOf(false) }
                                TextButton(
                                    onClick = { thinkingExpanded = !thinkingExpanded },
                                    contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp),
                                ) {
                                    Text(
                                        if (thinkingExpanded) "Hide thinking" else "Thinking",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = colors.assistantTimestamp,
                                    )
                                }
                                if (thinkingExpanded) {
                                    Text(
                                        text = thinking,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.onAssistantBubble.copy(alpha = 0.85f),
                                        modifier = Modifier.padding(bottom = 6.dp),
                                    )
                                }
                            }
                            if (msg.text.isNotEmpty() || thinking.isNullOrEmpty()) {
                                // Rewrite old "I cannot fulfill… use the Agent" walls to guided education.
                                val shown = ActionIntent.displayAssistantText(
                                    msg.text,
                                    java.util.Locale.getDefault().language,
                                )
                                AssistantResponseText(
                                    text = shown,
                                    color = colors.onAssistantBubble,
                                )
                            }
                        }
                    }
                }
                // Preserve long-press copying; assistant actions are also visible below the response.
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
        if (!mine && msg.text.isNotBlank() && !msg.isFlagged) ResponseActions(
            ActionIntent.displayAssistantText(msg.text, java.util.Locale.getDefault().language), ReportSource.LOCAL_CHAT,
        )
    }
}

/** Assistant-side thinking indicator — phase (loading prompt / writing) + elapsed. */
@Composable
private fun TypingBubble(phase: ai.quenderin.core.GenerationPhase = ai.quenderin.core.GenerationPhase.LOADING_PROMPT) {
    val colors = Quenderin.colors
    val t = rememberInfiniteTransition(label = "typing")
    var elapsedSec by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        elapsedSec = 0
        while (true) {
            delay(1_000)
            elapsedSec += 1
        }
    }
    val base = when (phase) {
        ai.quenderin.core.GenerationPhase.WRITING -> stringResource(R.string.chat_writing)
        else -> stringResource(R.string.chat_loading_prompt)
    }
    val label = if (elapsedSec < 1) {
        "$base…"
    } else {
        stringResource(R.string.chat_phase_elapsed, base, elapsedSec)
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) {
        Surface(color = colors.assistantBubble, shape = QuenderinShapes.assistantBubble) {
            Row(
                Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    for (i in 0 until 3) {
                        val a by t.animateFloat(
                            initialValue = 0.3f, targetValue = 1f,
                            animationSpec = infiniteRepeatable(
                                tween(600, delayMillis = i * 160), RepeatMode.Reverse,
                            ),
                            label = "dot$i",
                        )
                        Box(Modifier.size(7.dp).background(colors.assistantTimestamp.copy(alpha = a), CircleShape))
                    }
                }
                Text(
                    label,
                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                    color = colors.assistantTimestamp,
                )
            }
        }
    }
}

@Composable
private fun DayDivider(text: String) {
    val colors = Quenderin.colors
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Surface(color = colors.dayDivider, shape = CircleShape) {
            Text(
                text,
                style = MaterialTheme.typography.labelSmall,
                color = colors.onDayDivider,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EmptyState(
    model: ModelEntry,
    modifier: Modifier,
    conversationId: String = "new",
    guidanceNotes: Int = 0,
    skillCount: Int = 0,
    onSelectChat: (ModelEntry) -> Unit = {},
    onStarter: (ChatStarter) -> Unit = {},
) {
    Column(
        modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        ModelAvatar(size = 72.dp)
        Spacer(Modifier.height(16.dp))
        Text(
            stringResource(R.string.chat_empty_title, model.label),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            stringResource(R.string.chat_empty_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.widthIn(max = 280.dp),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        // Honest heads-up BEFORE the first disappointing answer (iOS EmptyChatState twin).
        val isLowQuality = Quantization.info(model.quantization)?.quality == "Low"
        if (isLowQuality) {
            Spacer(Modifier.height(8.dp))
            Text(
                stringResource(R.string.chat_low_quality_heads_up),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.widthIn(max = 300.dp),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
        }
        Spacer(Modifier.height(16.dp))
        OnDeviceCard(
            conversationId = conversationId,
            chatModel = model,
            guidanceNotes = guidanceNotes,
            skillCount = skillCount,
            onSelectChat = onSelectChat,
            modifier = Modifier.widthIn(max = 420.dp),
        )
        Spacer(Modifier.height(16.dp))
        Text(
            stringResource(R.string.chat_try_one),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .widthIn(max = 340.dp)
                .fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        FlowRow(
            modifier = Modifier.widthIn(max = 340.dp).fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val localeStarters = remember {
                ChatStarters.offlineChat(
                    java.util.Locale.getDefault().language,
                )
            }
            localeStarters.forEach { starter ->
                val chipDesc = stringResource(R.string.chat_try_starter_a11y, starter.title)
                Surface(
                    onClick = { onStarter(starter) },
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(10.dp),
                    border = androidx.compose.foundation.BorderStroke(
                        1.dp,
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.14f),
                    ),
                    modifier = Modifier.semantics { contentDescription = chipDesc },
                ) {
                    Text(
                        starter.title,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    )
                }
            }
        }
    }
}

// ── Composer: attach + pill text field + circular send (Stop while generating) ──
@Composable
private fun Composer(
    input: String,
    busy: Boolean,
    voiceOwner: String?,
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
            .padding(horizontal = 10.dp, vertical = 10.dp),
    ) {
        voiceStatus?.let { VoiceStatusLine(it) }
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Attach (paperclip) — geometry-stable 34dp circle, twin of iOS ChatView attach control.
            val attachDesc = stringResource(R.string.chat_attach_file)
            Box(
                Modifier
                    .size(34.dp)
                    .background(MaterialTheme.colorScheme.surfaceVariant, CircleShape)
                    .semantics { contentDescription = attachDesc }
                    .combinedClickable(
                        enabled = enabled,
                        onClick = onAttach,
                        onLongClick = {},
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text("＋", style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.width(8.dp))
            key(voiceOwner) {
                VoiceComposerButton(
                    enabled = enabled,
                    onTranscript = onVoiceTranscript,
                    onStatus = { voiceStatus = it },
                )
            }
            Spacer(Modifier.width(8.dp))
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = QuenderinShapes.pill,
                modifier = Modifier.weight(1f),
            ) {
                Box(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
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
                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        modifier = Modifier.fillMaxWidth().testTag("chat.composer").semantics { contentDescription = messageLabel },
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            // While generating, the same circular button becomes Stop (cancels the reply). Geometry is
            // identical in both states (48dp, CircleShape) — only the icon, colour, and action change, so the
            // button never resizes. When idle it's Send, dimmed until there's text or attachments.
            val canSend = enabled && (input.isNotBlank() || canSendWithAttachments)
            val active = busy || canSend
            val sendDesc = stringResource(R.string.chat_send)
            val stopDesc = stringResource(R.string.chat_stop)
            // Sendable state is signalled by COLOUR only (primary → 40% alpha) — never geometry.
            // UI_DESIGN_RULES §1: state must not drive transform/scale, so the button stays a fixed 48dp.
            Box(
                Modifier
                    .size(48.dp)
                    .testTag("chat.send")
                    .background(
                        if (active) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.primary.copy(alpha = 0.4f),
                        CircleShape,
                    )
                    .semantics { contentDescription = if (busy) stopDesc else sendDesc }
                    .combinedClickable(
                        enabled = active,
                        onClick = { if (busy) onStop() else onSend() },
                        onLongClick = {},
                    ),
                contentAlignment = Alignment.Center,
            ) {
                if (busy) StopIcon(MaterialTheme.colorScheme.onPrimary) else SendIcon(MaterialTheme.colorScheme.onPrimary)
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

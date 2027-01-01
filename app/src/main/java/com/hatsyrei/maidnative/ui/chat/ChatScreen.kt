package com.hatsyrei.maidnative.ui.chat

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.hatsyrei.maidnative.R
import com.hatsyrei.maidnative.data.store.AvatarStore
import com.hatsyrei.maidnative.domain.Attachment
import com.hatsyrei.maidnative.domain.ChatList
import com.hatsyrei.maidnative.domain.ChatStats
import com.hatsyrei.maidnative.domain.ChatThinking
import com.hatsyrei.maidnative.domain.ConversationDefaults
import com.hatsyrei.maidnative.domain.Prefill
import com.hatsyrei.maidnative.domain.PromptPreset
import com.hatsyrei.maidnative.domain.Compaction
import com.hatsyrei.maidnative.domain.ContextLimit
import com.hatsyrei.maidnative.domain.PromptPresets
import com.hatsyrei.maidnative.domain.tools.LinkedFile
import com.hatsyrei.maidnative.domain.tools.LinkedFileStore
import com.hatsyrei.maidnative.domain.tools.ToolText
import com.hatsyrei.maidnative.domain.tools.toolCalls
import com.hatsyrei.maidnative.domain.tree.MessageTree
import com.hatsyrei.maidnative.ui.common.TextInputDialog
import com.hatsyrei.maidnative.ui.common.rememberAvatar
import com.hatsyrei.maidnative.ui.markdown.clearMarkdownParseCache
import com.hatsyrei.maidnative.ui.markdown.rememberChatStreamingMarkdownState
import kotlin.math.abs
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    state: ChatUiState,
    streaming: State<StreamingText?>,
    actions: ChatActions,
    promptPresets: List<PromptPreset>,
) {
    val listState = rememberLazyListState()
    // One slot rather than four independent flags: the dialogs are mutually
    // exclusive by nature, and the type now says so.
    var dialog by remember { mutableStateOf<ChatDialog?>(null) }
    var exportRoot by remember { mutableStateOf<String?>(null) }
    var viewing by remember { mutableStateOf<Attachment?>(null) }
    // With the chat it was opened from, so relinking it from the viewer knows where.
    var viewingFile by remember { mutableStateOf<Pair<String, LinkedFile>?>(null) }
    var relinking by remember { mutableStateOf<Pair<String, LinkedFile>?>(null) }
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val archivedMessage = stringResource(R.string.drawer_archive_title)
    var archivedToast by remember { mutableStateOf<Toast?>(null) }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        val root = exportRoot
        if (uri != null && root != null) actions.exportConversation(root, uri)
        exportRoot = null
    }
    val relinkLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val target = relinking
        if (uri != null && target != null) actions.relinkFile(target.first, target.second, uri)
        relinking = null
    }
    val relink: (String, LinkedFile) -> Unit = { root, file ->
        relinking = root to file
        relinkLauncher.launch(arrayOf("*/*"))
    }
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris -> if (uris.isNotEmpty()) actions.importConversations(uris) }
    val backupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri -> if (uri != null) actions.backupAllChats(uri) }

    // Back button leaves the archive, then closes the drawer, instead of leaving the app.
    BackHandler(enabled = drawerState.isOpen) {
        if (state.showArchive) actions.showArchive(false) else scope.launch { drawerState.close() }
    }

    // Dismiss the soft keyboard when the drawer opens so it doesn't overlay the
    // conversation list (RN parity).
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(drawerState.isOpen) {
        if (drawerState.isOpen) {
            focusManager.clearFocus()
            keyboard?.hide()
        }
    }

    // `ChatList` scans every node of every conversation, and the drawer is
    // composed even while closed, so an inline call would re-scan (and hand the
    // drawer a fresh list instance, defeating skipping) on every streamed token.
    // `mappings` is reference-stable while streaming, so this recomputes only on
    // real tree changes.
    val chats = remember(state.mappings) { ChatList.main(state.mappings) }
    val archive = remember(state.mappings) { ChatList.archive(state.mappings) }

    // One menu at a time across both the message list and the drawer: Compose
    // gives sibling nodes no gesture arbitration, so two simultaneous
    // long-presses would otherwise each open their own popup.
    val menus = remember { MenuController() }

    CompositionLocalProvider(LocalMenuController provides menus) {
        ModalNavigationDrawer(
            drawerState = drawerState,
            drawerContent = {
                DrawerContent(
                    chats = chats,
                    archive = archive,
                    showArchive = state.showArchive,
                    activeRoot = state.root,
                    busy = state.busy,
                    // The sheet is hit-testable at every drag offset, so treat it as
                    // inert until it is fully open. The offset is the only exact
                    // signal: `currentValue` is the *settled* value (still `Open`
                    // throughout a closing drag) and `isAnimationRunning` is false
                    // while a finger is dragging. `Open` is anchored at 0f; the
                    // epsilon is sub-pixel slack so a settle landing a hair off zero
                    // can't leave the drawer permanently inert.
                    settled = {
                        drawerState.currentValue == DrawerValue.Open &&
                            abs(drawerState.currentOffset) < 1f
                    },
                    onSelect = actions.selectChat,
                    onNewChat = actions.newChat,
                    onPin = actions.setPinned,
                    onArchive = { id, archived ->
                        actions.setArchived(id, archived)
                        if (archived) {
                            // Replaced rather than queued when archiving several in a row.
                            archivedToast?.cancel()
                            archivedToast = Toast.makeText(context, archivedMessage, Toast.LENGTH_SHORT).also { it.show() }
                        }
                    },
                    onShowArchive = actions.showArchive,
                    onRename = { id, title -> dialog = ChatDialog.Rename(id, title) },
                    onDeleteChat = { id -> dialog = ChatDialog.DeleteChat(id) },
                    onExport = { id ->
                        exportRoot = id
                        exportLauncher.launch(actions.exportFileName(id))
                    },
                    onProperties = { id, title -> dialog = ChatDialog.Properties(id, title) },
                    onImport = { importLauncher.launch(arrayOf("application/json")) },
                    onBackupAll = { backupLauncher.launch(null) },
                )
            },
        ) {
            // Swiping the drawer open is a left-edge gesture, not a whole-screen one.
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .restrictDrawerOpenDrag(enabled = { drawerState.isClosed })
                    // The scrim only takes touches once the drawer has *settled* open,
                    // so the chat stays live behind a sheet that is animating over it.
                    // `isAnimationRunning` is true exactly when the drawer moves with
                    // no finger on it, so swallowing the gesture can't fight a drag.
                    .inertWhile { drawerState.isAnimationRunning },
            ) {
                ChatScaffold(
                    state = state,
                    streaming = streaming,
                    listState = listState,
                    actions = actions,
                    onOpenDrawer = { scope.launch { drawerState.open() } },
                    onOpenAttachment = { viewing = it },
                    onOpenFile = { root, file -> viewingFile = root to file },
                    onRelinkFile = relink,
                    onDialog = { dialog = it },
                )
            }
        }
    }

    val dismiss = { dialog = null }
    viewing?.let { attachment ->
        AttachmentViewer(
            attachment = attachment,
            onSave = { uri -> actions.saveAttachment(attachment, uri) },
            onDismiss = { viewing = null },
        )
    }
    when (val current = dialog) {
        null -> Unit

        is ChatDialog.Edit -> EditDialog(
            initial = current.initial,
            revise = current.revise,
            initialAttachments = current.attachments,
            initialCalls = current.calls,
            initialPrefill = current.prefill,
            onDismiss = dismiss,
            title = stringResource(
                when {
                    current.compaction -> R.string.chat_compaction
                    current.revise -> R.string.dialog_revise_message
                    else -> R.string.dialog_edit_message
                },
            ),
            description = if (current.compaction) stringResource(R.string.chat_compaction_description) else null,
            onConfirm = { text, attachments, calls, prefill ->
                if (current.revise) {
                    actions.revise(current.id, text, attachments, prefill)
                } else {
                    actions.edit(current.id, text, attachments, calls, prefill)
                }
                dismiss()
            },
        )

        ChatDialog.WriteCompaction -> EditDialog(
            initial = "",
            revise = false,
            initialAttachments = emptyList(),
            initialCalls = null,
            onDismiss = dismiss,
            onConfirm = { text, _, _, _ ->
                actions.writeCompaction(text)
                dismiss()
            },
            title = stringResource(R.string.chat_write_compaction),
            description = stringResource(R.string.chat_compaction_description),
        )

        is ChatDialog.Rename -> TextInputDialog(
            title = stringResource(R.string.chat_rename_title),
            initial = current.initial,
            confirmLabel = stringResource(R.string.action_rename),
            onDismiss = dismiss,
            onConfirm = { title ->
                actions.renameChat(current.id, title)
                dismiss()
            },
        )

        is ChatDialog.SystemPrompt -> TextInputDialog(
            title = stringResource(R.string.chat_system_prompt),
            initial = current.initial,
            confirmLabel = stringResource(R.string.action_save),
            onDismiss = dismiss,
            onConfirm = { text ->
                actions.setSystemPrompt(text)
                dismiss()
            },
            description = stringResource(R.string.chat_system_prompt_description),
            multiline = true,
        )

        ChatDialog.SavedPrompts -> {
            val current = state.systemPrompt
            PromptPresetManager(
                presets = promptPresets,
                current = current,
                onApply = { actions.setSystemPrompt(it.text) },
                onSave = actions.savePromptPreset,
                onDelete = actions.deletePromptPreset,
                onDismiss = dismiss,
                // Only a hand-written prompt would be lost: a saved or default one can be re-applied.
                confirmApply = { preset ->
                    val prompt = current.trim()
                    prompt != preset.text &&
                        !PromptPresets.isSaved(promptPresets, prompt) &&
                        prompt != state.settings.systemPrompt.trim() &&
                        prompt != ConversationDefaults.SYSTEM_PROMPT
                },
            )
        }

        is ChatDialog.DeleteMessage -> ConfirmDialog(
            title = stringResource(R.string.chat_delete_message_title),
            message = stringResource(R.string.chat_delete_message_confirm),
            onDismiss = dismiss,
            onConfirm = {
                actions.deleteMessage(current.id)
                dismiss()
            },
        )

        is ChatDialog.DeleteChat -> ConfirmDialog(
            title = stringResource(R.string.chat_delete_conversation_title),
            message = stringResource(R.string.chat_delete_conversation_confirm),
            onDismiss = dismiss,
            onConfirm = {
                actions.deleteChat(current.id)
                dismiss()
            },
        )

        is ChatDialog.Properties -> {
            // Keyed on the tree, so a streamed token (which replaces the state
            // object but not `mappings`) cannot re-run the scan, and the chat
            // the user never inspects is never scanned at all.
            val (stats, files, followable) = remember(state.mappings, current.id) {
                val thread = MessageTree.getConversation(state.mappings, current.id)
                Triple(ChatStats.of(thread), LinkedFileStore.inThread(thread), Compaction.canFollow(thread))
            }
            ChatPropertiesDialog(
                title = current.title,
                stats = stats,
                contextSize = ContextLimit.of(state.mappings[current.id]),
                modelContextSize = state.endpointModels.contextSize(state.settings.model),
                files = files,
                grantedFiles = state.grantedFiles,
                onOpenFile = { viewingFile = current.id to it },
                onUnlinkFile = { actions.unlinkFile(current.id, it) },
                onRelinkFile = { relink(current.id, it) },
                onSetContextSize = { actions.setContextSize(current.id, it) },
                // Only the open chat: the card streams into the thread on screen.
                canCompact = current.id == state.root && followable && !state.busy && state.ready,
                onCompact = {
                    actions.compact()
                    dismiss()
                },
                onDismiss = dismiss,
            )
        }
    }
    // After the dialogs, so a file opened from Properties shows above it.
    viewingFile?.let { (root, file) ->
        LinkedFileViewer(
            file = file,
            load = { actions.readFile(file) },
            onRelink = {
                viewingFile = null
                relink(root, file)
            },
            onDismiss = { viewingFile = null },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChatScaffold(
    state: ChatUiState,
    streaming: State<StreamingText?>,
    listState: LazyListState,
    actions: ChatActions,
    onOpenDrawer: () -> Unit,
    onOpenAttachment: (Attachment) -> Unit,
    onOpenFile: (rootId: String, LinkedFile) -> Unit,
    onRelinkFile: (rootId: String, LinkedFile) -> Unit,
    onDialog: (ChatDialog) -> Unit,
) {
    // A dismissed keyboard leaves the pill focused (blinking cursor); the next
    // touch on the conversation is what drops it. Kept out of the composer so a
    // list touch can reach it, and out of composition reads so an IME
    // transition doesn't invalidate the scaffold.
    val composerFocus = remember { ComposerFocus() }
    val focusManager = LocalFocusManager.current

    // The open chat as a whole: keyed on the tree, which a streamed token leaves alone.
    val openRoot = state.root
    val thread = remember(state.mappings, openRoot) {
        openRoot?.let { MessageTree.getConversation(state.mappings, it) }.orEmpty()
    }
    val stats = remember(thread) { ChatStats.of(thread) }
    val canCompact = !state.busy && Compaction.canFollow(thread)
    // The chat's own limit holds whatever model it is talking to; without one, the model's size stands in.
    val limit = ContextLimit.of(thread.firstOrNull()) ?: state.endpointModels.contextSize(state.settings.model)
    val level = ContextLimit.level(stats.conversationTokens, limit)
    val dismissed = openRoot?.let { state.dismissedWarnings[it] } ?: 0
    // Falling below a dismissed level (a compaction, a deletion) re-arms it.
    LaunchedEffect(openRoot, level < dismissed) {
        if (openRoot != null && level < dismissed) actions.dismissContextWarning(openRoot, level)
    }
    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(
                navigationIcon = {
                    IconButton(onClick = onOpenDrawer) {
                        Icon(Icons.Filled.Menu, contentDescription = stringResource(R.string.chat_conversations))
                    }
                },
                title = {
                    if (state.models.isNotEmpty()) {
                        ModelSelector(
                            models = rememberShownModels(state),
                            selected = state.settings.model,
                            onSelect = actions.selectModel,
                            names = state.endpointModels.names,
                        )
                    }
                },
                actions = {
                    IconButton(onClick = actions.openSettings) {
                        Icon(
                            Icons.Filled.Settings,
                            contentDescription = stringResource(R.string.settings),
                            modifier = Modifier.size(18.dp),
                        )
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .consumeWindowInsets(padding)
                .imePadding(),
        ) {
            // Reset to the top of the conversation whenever the active chat
            // changes. Guarded against re-firing on a fresh composition: this
            // screen is disposed and rebuilt every time the user visits
            // Settings, and an unguarded `LaunchedEffect(state.root)` would
            // then scroll back to the bottom and throw away the scroll
            // position that `SaveableStateHolder` just restored.
            var settledRoot by rememberSaveable { mutableStateOf<String?>(null) }
            LaunchedEffect(state.root) {
                if (state.root == settledRoot) return@LaunchedEffect
                settledRoot = state.root
                // Drop the previous chat's cached markdown parses so their ASTs
                // don't linger on the heap; the new conversation reparses on demand.
                clearMarkdownParseCache()
                listState.scrollToItem(0)
            }
            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clearFocusOnTouch(
                        active = { composerFocus.stale },
                        onClear = { focusManager.clearFocus() },
                    ),
            ) {
                // Bottom spacer (viewport height - 96dp) so the last message can be
                // scrolled up near the top and streaming text scrolled into view
                // (mirrors the RN app's ListFooterComponent).
                val spacerHeight = (maxHeight - 96.dp).coerceAtLeast(0.dp)
                // Precompute the parent -> children grouping once per structural
                // change instead of re-scanning every node's siblings on each
                // recomposition (getChildren is O(nodes), so the per-item lookup
                // was O(nodes^2) per frame in long chats). `state.mappings` is a
                // new instance only when the tree actually changes (edit, delete,
                // regenerate), so this stays valid across those and is skipped
                // during streaming (same instance, reference-equal key). Only the
                // active chat's nodes are grouped; the others are never looked up.
                val activeRoot = state.root
                val childrenByParent = remember(state.mappings, activeRoot) {
                    state.mappings.values.filter { it.root == activeRoot }.groupBy { it.parent }
                }
                // Hoisted above the list on purpose: `LazyColumn` disposes items
                // that scroll out of view, and the incremental parser is
                // append-only, so it cannot be rebuilt from scratch mid-stream.
                // `text` is already the reply alone — the trace never
                // reaches the markdown parser, where a raw `<think>` would be
                // read as an HTML block and swallow the text after it. Read
                // lazily, so a token does not recompose this scaffold.
                val streamingId = state.streamingId
                val streamingMarkdown = if (streamingId != null) {
                    rememberChatStreamingMarkdownState(streamingId) {
                        val live = streaming.value?.takeIf { it.id == streamingId }
                        // Text before the last tool marker renders as settled segments.
                        live?.text?.let { it.substring(ToolText.tailStart(it, live.calls)) }.orEmpty()
                    }
                } else {
                    null
                }
                // The visible thread: the system root shows as its own card above
                // the list. A streaming reply stays empty in the tree until the
                // stream ends or is stopped, then is written exactly once.
                val conversation = remember(thread) { thread.drop(1) }
                AnchorSentMessages(
                    listState = listState,
                    root = activeRoot,
                    conversation = conversation,
                    enabled = state.settings.autoScroll,
                )
                val latestId = conversation.lastOrNull()?.id
                val ready = state.ready
                // Decoded here rather than per bubble: every row would otherwise
                // hold its own copy of the same two bitmaps.
                val userAvatar = rememberAvatar(AvatarStore.Role.USER, state.settings.userAvatar)
                val assistantAvatar =
                    rememberAvatar(AvatarStore.Role.ASSISTANT, state.settings.assistantAvatar)
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item(key = "__system_prompt__") {
                        SystemPromptCard(
                            prompt = state.systemPrompt,
                            enabled = !state.busy,
                            onEdit = { onDialog(ChatDialog.SystemPrompt(state.systemPrompt)) },
                            onPresets = { onDialog(ChatDialog.SavedPrompts) },
                        )
                    }
                    // Roles differ in structure (footnote, reasoning, branch
                    // controls), so keep their subtrees out of each other's
                    // reuse pool.
                    items(
                        conversation,
                        key = { it.id },
                        contentType = { if (Compaction.isCompaction(it)) "compaction" else it.role },
                    ) { node ->
                        val siblings = node.parent?.let { childrenByParent[it] }
                            ?: emptyList()
                        val index = siblings.indexOfFirst { it.id == node.id }
                        if (Compaction.isCompaction(node)) {
                            CompactionCard(
                                node = node,
                                siblingIndex = index,
                                siblingCount = siblings.size,
                                busy = state.busy,
                                ready = ready,
                                onRegenerate = { actions.regenerate(node.id) },
                                onEdit = {
                                    onDialog(ChatDialog.Edit(node.id, node.content, false, emptyList(), compaction = true))
                                },
                                onDelete = { onDialog(ChatDialog.DeleteMessage(node.id)) },
                                onPrevBranch = { node.parent?.let(actions.prevBranch) },
                                onNextBranch = { node.parent?.let(actions.nextBranch) },
                                streamingState = streamingMarkdown.takeIf { node.id == streamingId },
                                streaming = streaming.takeIf { node.id == streamingId },
                            )
                            return@items
                        }
                        MessageItem(
                            node = node,
                            siblingIndex = index,
                            siblingCount = siblings.size,
                            busy = state.busy,
                            ready = ready,
                            isLatest = node.id == latestId,
                            userName = state.settings.userName,
                            assistantName = state.settings.assistantName,
                            userAvatar = userAvatar,
                            assistantAvatar = assistantAvatar,
                            onRegenerate = { actions.regenerate(node.id) },
                            onDelete = { onDialog(ChatDialog.DeleteMessage(node.id)) },
                            onRequestEdit = { revise ->
                                onDialog(
                                    ChatDialog.Edit(
                                        node.id,
                                        node.content,
                                        revise,
                                        node.attachments,
                                        calls = node.toolCalls().takeIf { node.role == "assistant" },
                                        prefill = Prefill.of(node),
                                    ),
                                )
                            },
                            onOpenAttachment = onOpenAttachment,
                            onOpenFile = { onOpenFile(node.root, it) },
                            onUnlinkFile = { actions.unlinkFile(node.root, it) },
                            onRelinkFile = { onRelinkFile(node.root, it) },
                            grantedFiles = state.grantedFiles,
                            onApproveTools = actions.approveTools,
                            onPrevBranch = { node.parent?.let(actions.prevBranch) },
                            onNextBranch = { node.parent?.let(actions.nextBranch) },
                            streamingState = streamingMarkdown.takeIf { node.id == streamingId },
                            streaming = streaming.takeIf { node.id == streamingId },
                        )
                    }
                    if (conversation.isNotEmpty()) {
                        item(key = "__bottom_spacer__") {
                            Spacer(Modifier.height(spacerHeight))
                        }
                    }
                }
                DraggableScrollbar(
                    listState = listState,
                    modifier = Modifier.align(Alignment.TopEnd),
                    trailingSpacerHeight = spacerHeight,
                    resetKey = state.root,
                )
                // Inset past the scrollbar's grab strip on the right edge.
                JumpToLatestButton(
                    listState = listState,
                    latestIndex = conversation.size,
                    // A send changes the newest message; a reply finishing clears streamingId.
                    wakeKey = latestId to streamingId,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 24.dp, bottom = 16.dp),
                )
            }
            state.error?.let { err ->
                Notice(text = err, color = MaterialTheme.colorScheme.error, onDismiss = actions.dismissError)
            }
            val used = stats.conversationTokens
            if (openRoot != null && limit != null && used != null && level > dismissed) {
                val qualifier = when (stats.sizeAccuracy) {
                    ChatStats.SizeAccuracy.AT_LEAST -> "\u2265 "
                    ChatStats.SizeAccuracy.AT_MOST -> "\u2264 "
                    ChatStats.SizeAccuracy.EXACT -> ""
                }
                Notice(
                    text = stringResource(
                        if (used >= limit) R.string.context_warning_full else R.string.context_warning_near,
                        qualifier + used.formatted(),
                        limit.formatted(),
                    ),
                    color = WarningColor,
                    onDismiss = { actions.dismissContextWarning(openRoot, level) },
                    action = stringResource(R.string.chat_compact),
                    actionEnabled = canCompact && state.ready,
                    onAction = actions.compact,
                )
            }
            Composer(
                enabled = state.ready,
                busy = state.busy,
                focus = composerFocus,
                attachments = state.pendingAttachments,
                files = state.pendingFiles,
                fileTools = state.fileTools,
                modalities = state.activeModalities,
                onAttach = actions.attach,
                onRemoveAttachment = actions.removeAttachment,
                onLinkFiles = actions.linkFiles,
                onRemoveFile = actions.removePendingFile,
                onOpenAttachment = onOpenAttachment,
                sharedText = state.sharedText,
                onTakeSharedText = actions.takeSharedText,
                onSubmit = actions.submit,
                onStop = actions.stop,
                prefill = state.pendingPrefill,
                onPrefill = actions.setPrefill,
                canCompact = canCompact,
                onCompact = actions.compact,
                onWriteCompaction = { onDialog(ChatDialog.WriteCompaction) },
                thinking = ChatThinking.of(thread.firstOrNull()),
                globalThinking = state.endpointModels.thinking(state.settings.model, state.settings.thinking),
                thinkingLevels = state.endpointModels.levels(state.settings.model, state.settings.thinkingLevels),
                onThinking = actions.setChatThinking,
            )
        }
    }
}

/** The models the pickers list: the hidden ones left out, the one in use kept. */
@Composable
internal fun rememberShownModels(state: ChatUiState): List<String> =
    remember(state.models, state.endpointModels, state.settings.model) {
        state.endpointModels.visible(state.models, state.settings.model)
    }

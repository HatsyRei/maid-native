package com.hatsyrei.maidnative.ui.chat

import android.app.Application
import android.net.Uri
import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.hatsyrei.maidnative.R
import com.hatsyrei.maidnative.data.db.MaidDatabase
import com.hatsyrei.maidnative.data.db.MessageRepository
import com.hatsyrei.maidnative.data.prefs.SettingsRepository
import com.hatsyrei.maidnative.data.remote.Endpoints
import com.hatsyrei.maidnative.data.remote.McpClient
import com.hatsyrei.maidnative.data.remote.OpenAiClient
import com.hatsyrei.maidnative.data.store.AttachmentStore
import com.hatsyrei.maidnative.data.store.SharedFile
import com.hatsyrei.maidnative.data.store.ChatTransfer
import com.hatsyrei.maidnative.data.store.ConversationFileStore
import com.hatsyrei.maidnative.data.store.LinkedDocuments
import com.hatsyrei.maidnative.domain.Attachment
import com.hatsyrei.maidnative.domain.ChatList
import com.hatsyrei.maidnative.domain.ChatThinking
import com.hatsyrei.maidnative.domain.ChatTitles
import com.hatsyrei.maidnative.domain.Compaction
import com.hatsyrei.maidnative.domain.ContextLimit
import com.hatsyrei.maidnative.domain.ConversationDefaults
import com.hatsyrei.maidnative.domain.EndpointModels
import com.hatsyrei.maidnative.domain.Modalities
import com.hatsyrei.maidnative.domain.Prefill
import com.hatsyrei.maidnative.domain.Thinking
import com.hatsyrei.maidnative.domain.Reasoning
import com.hatsyrei.maidnative.domain.tools.FileTools
import com.hatsyrei.maidnative.domain.tools.LinkedFile
import com.hatsyrei.maidnative.domain.tools.LinkedFileStore
import com.hatsyrei.maidnative.domain.tools.Mcp
import com.hatsyrei.maidnative.domain.tools.RunJavaScript
import com.hatsyrei.maidnative.domain.tools.ToolCallStore
import com.hatsyrei.maidnative.domain.tools.ToolCalls
import com.hatsyrei.maidnative.domain.tools.ToolText
import com.hatsyrei.maidnative.domain.tools.Tools
import com.hatsyrei.maidnative.domain.tools.WebSearch
import com.hatsyrei.maidnative.domain.tools.linkedFiles
import com.hatsyrei.maidnative.domain.tree.Mappings
import com.hatsyrei.maidnative.domain.tree.MessageTree
import com.hatsyrei.maidnative.ui.common.appString
import com.hatsyrei.maidnative.ui.common.userMessage
import com.hatsyrei.maidnative.ui.settings.SettingsController
import com.hatsyrei.maidnative.ui.theme.ThemeSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.consumeAsFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

@Immutable
data class ChatUiState(
    val mappings: Mappings = LinkedHashMap(),
    val root: String? = null,
    val models: List<String> = emptyList(),
    /** What the user set for the models of the active endpoint, when it is a saved one. */
    val endpointModels: EndpointModels = EndpointModels(),
    /** What the endpoint reports; [modalitiesOf] adds the user's own settings. */
    val modalities: Map<String, Modalities> = emptyMap(),
    val pendingAttachments: List<Attachment> = emptyList(),
    /** Linked on the next message; the grant is already held. */
    val pendingFiles: List<LinkedFile> = emptyList(),
    /** URIs of linked files the app still holds a grant for; null until first read. */
    val grantedFiles: Set<String>? = null,
    /** False until the stored chats are read and stray files swept; a chat or file added before then could be lost. */
    val loaded: Boolean = false,
    /** Content from another app waiting for the user to pick a chat and a model. */
    val share: Share? = null,
    /** Shared text on its way into the composer's field, which takes and clears it. */
    val sharedText: String = "",
    /** What the next reply is made to start with; empty for none. */
    val pendingPrefill: String = "",
    val settings: SettingsRepository.Settings = SettingsRepository.Settings(),
    val busy: Boolean = false,
    val scanning: Boolean = false,
    val refreshingModels: Boolean = false,
    val foundURL: String? = null,
    val error: String? = null,
    /**
     * Something the app did to the stored credentials that the user has to know
     * about — a key dropped because the endpoint moved, or a key that could not
     * be stored. Kept apart from [error] so a subsequent model fetch, which
     * clears [error] on success, cannot wipe it.
     */
    val credentialNotice: String? = null,
    /** The node a stream is filling; its text is published via [ChatViewModel.streaming]. */
    val streamingId: String? = null,
    /** Per chat, the context warning level last dismissed; kept for the session only. */
    val dismissedWarnings: Map<String, Int> = emptyMap(),
    /** The drawer lists the archive; kept for the session only. */
    val showArchive: Boolean = false,
) {
    /**
     * The system prompt in force for the active chat: the root node *is* the
     * system message. Until a conversation exists there is no node to read, so
     * fall back to the default every new chat would be seeded with.
     */
    val systemPrompt: String
        get() = root?.let { mappings[it]?.content }
            ?: settings.systemPrompt.ifEmpty { SettingsRepository.DEFAULT_SYSTEM_PROMPT }

    val ready: Boolean
        get() = settings.model.isNotEmpty() && models.contains(settings.model)

    val fileTools: Boolean
        get() = FileTools.name in settings.enabledTools

    /**
     * What [model] accepts: what the user set for it, else what the endpoint
     * reports. Absent from the map means the endpoint never described it,
     * which stays UNKNOWN rather than becoming a denial.
     */
    fun modalitiesOf(model: String): Modalities =
        endpointModels.modalities(model, modalities[model] ?: Modalities.UNKNOWN)

    /** Capabilities of the model that would receive the next message. */
    val activeModalities: Modalities
        get() = modalitiesOf(settings.model)
}

/** What another app shared: [files] are only copied once the user picks a chat. */
@Immutable
data class Share(val files: List<SharedFile>, val text: String) {
    val kinds: Set<Attachment.Kind> get() = files.mapNotNullTo(LinkedHashSet()) { it.kind }

    /** Nothing in it can go into a chat. */
    val empty: Boolean get() = kinds.isEmpty() && text.isBlank()

    /** The ones of [models] that can take everything shared, as far as is known. */
    fun models(models: List<String>, modalitiesOf: (String) -> Modalities): List<String> =
        models.filter { modalitiesOf(it).permits(kinds) }
}

/**
 * The reply in flight for node [id]. [text] holds the reply and the traces of
 * requests already done, in place; the trace still growing is carried
 * separately in [reasoning], so nothing has to re-split it per token.
 */
@Immutable
data class StreamingText(
    val id: String,
    val text: String = "",
    val reasoning: String = "",
    val calls: ToolCalls = emptyMap(),
    /** Ids of the calls waiting for the user's approval. */
    val awaiting: Set<String> = emptySet(),
    /** Which of [retries] the request in flight is waiting on; 0 when it is not retrying. */
    val retry: Int = 0,
    val retries: Int = 0,
    /** Why the attempt [retry] replaces failed, as told to the user. */
    val retryReason: String? = null,
)

class ChatViewModel(app: Application) : AndroidViewModel(app) {

    private val settingsRepo = SettingsRepository(app)
    private val client = OpenAiClient()
    private val mcp = McpClient()
    private val repo = MessageRepository(MaidDatabase.get(app).messageDao())
    private val fileStore = ConversationFileStore(app.contentResolver)
    private val attachmentStore = AttachmentStore(app)
    private val transfer = ChatTransfer(fileStore, attachmentStore)
    private val documents = LinkedDocuments(app.contentResolver)
    private val legacyFile = File(app.filesDir, "messages.json")

    private fun text(@StringRes id: Int, vararg args: Any?): String = getApplication<Application>().appString(id, *args)

    private fun Throwable.userMessage(): String? = userMessage(getApplication())

    private val _state = MutableStateFlow(ChatUiState())
    val state: StateFlow<ChatUiState> = _state.asStateFlow()

    // Apart from [state] so a streamed token recomposes only the bubble it grows.
    private val _streaming = MutableStateFlow<StreamingText?>(null)
    val streaming: StateFlow<StreamingText?> = _streaming.asStateFlow()

    // One upstream subscription, so each DataStore write is decoded once.
    private val settings = settingsRepo.settings
        .shareIn(viewModelScope, SharingStarted.Eagerly, replay = 1)

    // Kept apart from [state] so the theme (which sits above the whole app) is
    // not recomposed by every streamed token.
    val theme: StateFlow<ThemeSettings> = settings
        .map {
            ThemeSettings(
                accentColor = it.accentColor,
                nameplate = it.nameplate,
                nameplateStamp = it.nameplateStamp,
                tintSurfaces = it.tintSurfaces,
                avatarSize = it.avatarSize,
            )
        }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, ThemeSettings())

    /** Everything the Settings screen changes; it reports through [state] as the chat does. */
    internal val settingsController = SettingsController(app, viewModelScope, settingsRepo, _state, mcp, client)

    private val stream = StreamController(viewModelScope, client)

    private val titler = ChatTitler(viewModelScope, client, { _state.value.mappings }, ::applyTitle)

    // Completed when the reply in flight ends: true if it finished, false on an error or Stop.
    private var replyDone: CompletableDeferred<Boolean>? = null

    private sealed interface AskTarget {
        data class Switch(val name: String) : AskTarget

        data class Server(val server: String, val tool: String) : AskTarget
    }

    // For the reply in flight: tool name to what "Don't ask again" changes.
    private var askTargets: Map<String, AskTarget> = emptyMap()

    // Guards the automatic model fetch so it runs at most once per app launch
    // (plus once per endpoint change). A failed fetch leaves the models list
    // empty; without this flag the settings collector would re-fetch on every
    // subsequent settings emission, hammering an unreachable endpoint and
    // draining the battery. After a failure the user re-triggers a fetch
    // manually via the Settings refresh/scan buttons.
    private var autoFetchedModels = false

    // Coalesces persist requests: a single consumer serializes writes (so the
    // repository's diff state is never touched concurrently) and CONFLATED
    // keeps only the latest pending snapshot, collapsing bursts (e.g. rapid
    // branch navigation) into one incremental write.
    private val saveRequests = Channel<Mappings>(Channel.CONFLATED)

    /**
     * Apply a pure [MessageTree] operation to the current tree, commit it, and
     * persist. Every tree edit shares this shape: refuse while a stream is in
     * flight, then honour the referential-equality no-op that [MessageTree]
     * returns when the operation changed nothing.
     */
    private inline fun mutateTree(op: (Mappings) -> Mappings) {
        if (_state.value.busy) return
        val current = _state.value.mappings
        val next = op(current)
        if (next === current) return
        _state.update { it.copy(mappings = next) }
        persist()
    }

    init {
        RunJavaScript.attach(app)
        viewModelScope.launch {
            val loaded = repo.load(legacyFile)
            // Reopen whatever chat the last session ended on; fall back to the
            // most recent conversation if it has since been deleted.
            val remembered = settingsRepo.activeChat.first()
            val root = remembered?.takeIf { loaded[it]?.root == it } ?: ChatList.mostRecent(loaded)?.id
            _state.update { it.copy(mappings = loaded, root = root) }
            withContext(Dispatchers.IO) {
                // Pending files are read back from state, not `loaded`: a pick
                // that beat the load home would otherwise be swept out of it.
                val referenced = loaded.values
                    .flatMapTo(HashSet()) { node -> node.attachments.map { it.path } }
                _state.value.pendingAttachments.mapTo(referenced) { it.path }
                attachmentStore.sweep(referenced)
            }
            _state.update { it.copy(loaded = true) }
            releaseUnlinked()
            // Recorded here rather than at each call site that moves the active
            // root (new/select/delete/first submit).
            _state.map { it.root }
                .distinctUntilChanged()
                .collect { settingsRepo.setActiveChat(it) }
        }
        viewModelScope.launch {
            saveRequests.consumeAsFlow().collect { snapshot ->
                try {
                    repo.save(snapshot)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Best-effort: the next snapshot retries the full state.
                }
            }
        }
        viewModelScope.launch {
            combine(
                _state.map { it.settings.baseURL to it.settings.apiKey }.distinctUntilChanged(),
                settingsController.presets,
            ) { (url, key), presets ->
                presets.firstOrNull { it.matches(url, key) }?.models ?: EndpointModels()
            }
                .distinctUntilChanged()
                .collect { models -> _state.update { it.copy(endpointModels = models) } }
        }
        viewModelScope.launch {
            settings.collect { s ->
                val prev = _state.value.settings
                // Toggling HTTP re-opens or closes a cleartext endpoint, so it
                // counts as a change for one; refreshModels then fetches or blocks.
                val changedEndpoint = s.baseURL != prev.baseURL || s.apiKey != prev.apiKey ||
                    (s.allowCleartext != prev.allowCleartext && Endpoints.isCleartext(s.baseURL))
                _state.update { it.copy(settings = s) }
                // Fetch models once on launch, and again only when the endpoint
                // actually changes. Never auto-retry after a failure: doing so
                // would re-connect on every settings emission and drain the
                // battery. The user re-triggers a fetch via the Settings
                // refresh/scan buttons (which call refreshModels directly).
                if (!autoFetchedModels || changedEndpoint) {
                    val firstLaunch = !autoFetchedModels
                    autoFetchedModels = true
                    // The startup fetch fails silently so opening the app
                    // offline doesn't cover the (locally-stored) conversation
                    // with a network-error banner. An endpoint change is an
                    // explicit user action, so surface its failures.
                    refreshModels(silent = firstLaunch)
                }
            }
        }
    }

    /** Manual model refresh (Settings button / scan): surfaces failures to the user. */
    fun refreshModels() = refreshModels(silent = false)

    private fun refreshModels(silent: Boolean) {
        // Ignore overlapping requests (e.g. spam-tapping Refresh) so we never
        // fire N concurrent /models calls. The button is also disabled in the
        // UI while this flag is set; this guard covers the non-UI callers.
        if (_state.value.refreshingModels) return
        _state.update { it.copy(refreshingModels = true) }
        viewModelScope.launch {
            try {
                val s = _state.value.settings
                if (settingsController.cleartextBlocked(s.baseURL)) {
                    _state.update {
                        it.copy(
                            models = emptyList(),
                            modalities = emptyMap(),
                            error = if (silent) it.error else text(R.string.error_cleartext_blocked),
                        )
                    }
                    return@launch
                }
                val result = withContext(Dispatchers.IO) {
                    runCatching { client.listModels(OpenAiClient.Config(s.baseURL, s.apiKey, s.model)) }
                }
                result.onSuccess { fetched ->
                    val ids = fetched.map { it.id }
                    val current = _state.value.settings.model
                    _state.update { state ->
                        state.copy(
                            models = ids,
                            modalities = fetched.associate { it.id to it.modalities },
                            error = null,
                        )
                    }
                    // Auto-select a model if none valid (mirrors open-ai.tsx), passing over hidden ones.
                    if (ids.isNotEmpty() && (current.isEmpty() || !ids.contains(current))) {
                        val shown = _state.value.endpointModels
                        settingsController.setModel(ids.firstOrNull(shown::shown) ?: ids.first())
                    }
                }.onFailure { failure ->
                    // Silent (startup) failures leave the reading surface clean;
                    // user-initiated failures show the error banner.
                    _state.update {
                        it.copy(
                            models = emptyList(),
                            modalities = emptyMap(),
                            error = if (silent) it.error else failure.userMessage(),
                        )
                    }
                }
            } finally {
                _state.update { it.copy(refreshingModels = false) }
            }
        }
    }

    /**
     * Seed a conversation: its root node *is* the system message. [prompt]
     * defaults to the configured persona, which is what every path that creates
     * a chat implicitly wants.
     */
    private fun addSystemRoot(
        mappings: Mappings,
        id: String,
        prompt: String = _state.value.settings.systemPrompt
            .ifEmpty { SettingsRepository.DEFAULT_SYSTEM_PROMPT },
    ): Mappings = MessageTree.addNode(
        mappings, id, "system", prompt,
        null, null, null, mapOf("title" to ConversationDefaults.CHAT_TITLE),
    )

    fun newChat() {
        // Mirror drawer-content.tsx `createChat`: create the system root node up
        // front so the conversation shows in the drawer immediately, then make it
        // the active chat. The first `submit` then attaches to this existing root.
        val rootId = UUID.randomUUID().toString()
        _state.update { it.copy(mappings = addSystemRoot(it.mappings, rootId), root = rootId, showArchive = false) }
        persist()
    }

    /** Whether the drawer lists the archive instead of the other chats. */
    fun showArchive(show: Boolean) = _state.update { it.copy(showArchive = show) }

    /** Switch the active conversation to an existing root. */
    fun selectChat(rootId: String) {
        if (rootId == _state.value.root) return
        _state.update { it.copy(root = rootId) }
    }

    /**
     * Edit the active conversation's system prompt, i.e. its root node's content.
     * With no conversation yet the root is materialised here, so a persona can be
     * set before the first message (`submit` then attaches to this root).
     */
    fun setSystemPrompt(text: String) {
        val prompt = text.trim().ifEmpty {
            _state.value.settings.systemPrompt.ifEmpty { SettingsRepository.DEFAULT_SYSTEM_PROMPT }
        }
        val rootId = _state.value.root
        if (rootId != null) {
            mutateTree { MessageTree.setContent(it, rootId, prompt) }
            return
        }
        val id = UUID.randomUUID().toString()
        _state.update { it.copy(mappings = addSystemRoot(it.mappings, id, prompt), root = id) }
        persist()
    }

    /** Rename a conversation by updating its root node's title metadata. */
    fun renameChat(rootId: String, title: String) {
        val t = title.trim().ifEmpty { ConversationDefaults.CHAT_TITLE }
        mutateTree { MessageTree.updateContent(it, rootId, { c -> c }, { m -> m + ("title" to t) }) }
    }

    fun setPinned(rootId: String, pinned: Boolean) = editList { ChatList.setPinned(it, rootId, pinned) }

    /** An open chat stays open; it only changes lists. */
    fun setArchived(rootId: String, archived: Boolean) = editList { ChatList.setArchived(it, rootId, archived) }

    /** Past the busy guard, like the context size: only the root changes. */
    private inline fun editList(op: (Mappings) -> Mappings) {
        val current = _state.value.mappings
        val next = op(current)
        if (next === current) return
        _state.update { it.copy(mappings = next) }
        persist()
    }

    /**
     * Set chat [rootId]'s context size; null clears it. Written past the busy
     * guard, like a title: only the root's metadata changes.
     */
    fun setContextSize(rootId: String, size: Int?) {
        val current = _state.value.mappings
        if (rootId !in current) return
        val next = MessageTree.updateContent(current, rootId, { it }, { m -> ContextLimit.writeInto(size, m) })
        if (next === current) return
        _state.update { it.copy(mappings = next) }
        persist()
    }

    /**
     * Set the active chat's own Thinking; null hands it back to the global
     * setting. Like [setSystemPrompt], a chat not yet started gets its root here.
     */
    fun setChatThinking(thinking: Thinking?) {
        val rootId = _state.value.root
        if (rootId == null) {
            if (thinking == null) return
            val id = UUID.randomUUID().toString()
            _state.update { s ->
                val seeded = addSystemRoot(s.mappings, id)
                val next = MessageTree.updateContent(seeded, id, { it }, { m -> ChatThinking.writeInto(thinking, m) })
                s.copy(mappings = next, root = id)
            }
            persist()
            return
        }
        val current = _state.value.mappings
        if (rootId !in current) return
        val next = MessageTree.updateContent(current, rootId, { it }, { m -> ChatThinking.writeInto(thinking, m) })
        if (next === current) return
        _state.update { it.copy(mappings = next) }
        persist()
    }

    fun dismissError() = _state.update { it.copy(error = null) }

    /** Hide chat [rootId]'s context warning until it reaches a level above [level]. */
    fun dismissContextWarning(rootId: String, level: Int) =
        _state.update { it.copy(dismissedWarnings = it.dismissedWarnings + (rootId to level)) }

    /** Delete an entire conversation (root + descendants). */
    fun deleteChat(rootId: String) = deleteSubtree(rootId)

    /** Suggested export filename for a conversation: its title + `.json`. */
    fun exportFileName(rootId: String): String = transfer.fileName(_state.value.mappings[rootId])

    /** Write a single conversation (root + descendants) to [uri] as JSON. */
    fun exportConversation(rootId: String, uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val nodes = _state.value.mappings.values.filter { it.root == rootId }
                if (nodes.isEmpty()) error(text(R.string.error_conversation_empty))
                transfer.export(nodes, uri, _state.value.settings.exportMedia)
            }.onFailure { failure ->
                _state.update { it.copy(error = text(R.string.error_export_failed, failure.message)) }
            }
        }
    }

    /** Back up every conversation into the user-picked directory [treeUri] (the RN "backup all chats"). */
    fun backupAllChats(treeUri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                transfer.backup(_state.value.mappings, treeUri, _state.value.settings.exportMedia)
            }.onFailure { failure ->
                _state.update { it.copy(error = text(R.string.error_backup_failed, failure.message)) }
            }
        }
    }

    /** Import conversation files, merged by original id. The active conversation is left unchanged. */
    fun importConversations(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            val before = _state.value.mappings
            val merged = withContext(Dispatchers.IO) { transfer.import(before, uris) }
            if (merged != before) {
                _state.update { it.copy(mappings = merged) }
                persist()
                // Re-importing an export replaces its nodes, stranding the
                // files the previous import had unpacked for them.
                pruneOrphans(before, merged)
            }
        }
    }

    /** Mirrors prompt-button.tsx: build system/user/assistant nodes, then stream. */
    fun submit(text: String) {
        val prompt = text.trim()
        val pending = _state.value.pendingAttachments
        val files = _state.value.pendingFiles
        if ((prompt.isEmpty() && pending.isEmpty() && files.isEmpty()) || _state.value.busy) return

        var next = _state.value.mappings
        val existingRoot = _state.value.root

        val parent: String
        if (existingRoot != null) {
            val thread = MessageTree.getConversation(next, existingRoot)
            parent = thread.last().id
        } else {
            parent = UUID.randomUUID().toString()
            next = addSystemRoot(next, parent)
        }
        val rootId = existingRoot ?: parent

        val userId = UUID.randomUUID().toString()
        next = MessageTree.addNode(
            next, userId, "user", prompt, rootId, parent, null,
            metadata = Prefill.writeInto(_state.value.pendingPrefill, LinkedFileStore.writeInto(files, emptyMap())),
            attachments = pending,
        )

        val responseId = UUID.randomUUID().toString()
        next = MessageTree.addNode(next, responseId, "assistant", "", rootId, userId)

        // The attachments now belong to the message, so the composer lets go of
        // them without deleting the files.
        _state.update {
            it.copy(
                mappings = next,
                root = rootId,
                pendingAttachments = emptyList(),
                pendingFiles = emptyList(),
                pendingPrefill = "",
            )
        }
        startStream(rootId, responseId)
    }

    /** Stage what the next reply starts with; empty clears it. */
    fun setPrefill(text: String) {
        _state.update { it.copy(pendingPrefill = text) }
    }

    /** Copy a picked file into app storage and stage it on the next message. */
    fun attach(uri: Uri, kind: Attachment.Kind) = attach(listOf(uri to kind))

    /** One failure does not stop the rest. */
    private fun attach(files: List<Pair<Uri, Attachment.Kind>>) {
        if (files.isEmpty()) return
        viewModelScope.launch {
            val failures = ArrayList<String>()
            for ((uri, kind) in files) {
                when (val result = withContext(Dispatchers.IO) { attachmentStore.import(uri, kind) }) {
                    is AttachmentStore.ImportResult.Failure -> failures += result.reason
                    is AttachmentStore.ImportResult.Success ->
                        _state.update { it.copy(pendingAttachments = it.pendingAttachments + result.attachment) }
                }
            }
            _state.update { it.copy(error = failures.joinToString("\n").ifEmpty { null }) }
        }
    }

    /** Hold what another app shared until the user says where it goes; a newer share replaces it. */
    fun receiveShare(uris: List<Uri>, text: String) {
        viewModelScope.launch {
            val files = withContext(Dispatchers.IO) { uris.map(attachmentStore::identify) }
            _state.update { it.copy(share = Share(files, text)) }
        }
    }

    /** The waiting share with something taken off it; one with nothing left is dismissed. */
    fun updateShare(share: Share) =
        _state.update { it.copy(share = share.takeIf { s -> s.files.isNotEmpty() || s.text.isNotBlank() }) }

    fun dismissShare() = _state.update { it.copy(share = null) }

    /**
     * Stage the waiting share in chat [rootId], or a new one when null, and
     * switch to [model] unless it is null. Nothing is sent: the user may still want to add a question.
     */
    fun acceptShare(rootId: String?, model: String?) {
        val share = _state.value.share ?: return
        if (rootId == null) newChat() else selectChat(rootId)
        if (model != null && model != _state.value.settings.model) settingsController.setModel(model)
        _state.update { it.copy(share = null, sharedText = share.text) }
        attach(share.files.mapNotNull { file -> file.kind?.let { file.uri to it } })
    }

    fun takeSharedText() = _state.update { it.copy(sharedText = "") }

    fun removeAttachment(attachment: Attachment) {
        _state.update { it.copy(pendingAttachments = it.pendingAttachments - attachment) }
        viewModelScope.launch(Dispatchers.IO) { attachmentStore.delete(listOf(attachment)) }
    }

    /** Keep access to picked documents and stage them on the next message; one failure does not stop the rest. */
    fun linkFiles(uris: List<Uri>, created: Boolean) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            val results = withContext(Dispatchers.IO) { uris.map { runCatching { documents.link(it, created) } } }
            val linked = results.mapNotNull { it.getOrNull() }
            val failures = results.mapNotNull { it.exceptionOrNull()?.message }
            val error = when {
                failures.isEmpty() -> null
                uris.size == 1 -> text(R.string.error_link_failed, failures.single())
                else -> text(R.string.error_link_failed_some, failures.size, uris.size, failures.joinToString("; "))
            }
            _state.update { s ->
                val added = linked.filter { file -> s.pendingFiles.none { it.uri == file.uri } }.distinctBy { it.uri }
                s.copy(pendingFiles = s.pendingFiles + added, error = error)
            }
            refreshGrants()
        }
    }

    /**
     * Point every link to [old] in chat [rootId] at the document at [uri]
     * instead: for a file whose grant was lost (an imported chat, a deleted
     * chat that held the last link) or that moved.
     */
    fun relinkFile(rootId: String, old: LinkedFile, uri: Uri) {
        viewModelScope.launch {
            val file = withContext(Dispatchers.IO) {
                runCatching { documents.link(uri, created = false, known = old.name) }
            }.getOrElse { failure ->
                _state.update { it.copy(error = text(R.string.error_link_failed, failure.message)) }
                return@launch
            }
            val current = _state.value.mappings
            var next = current
            for (node in current.values) {
                if (node.root != rootId) continue
                val files = node.linkedFiles()
                if (files.none { it.uri == old.uri }) continue
                val swapped = files.map { if (it.uri == old.uri) file else it }.distinctBy { it.uri }
                next = MessageTree.updateContent(next, node.id, { it }, metadata = { m ->
                    LinkedFileStore.writeInto(swapped, m)
                })
            }
            if (next !== current) {
                _state.update { it.copy(mappings = next, error = null) }
                persist()
            }
            releaseUnlinked()
        }
    }

    /** Re-reads which linked files are reachable; grants can be revoked while the app is away. */
    fun refreshGrants() {
        viewModelScope.launch {
            val granted = withContext(Dispatchers.IO) { runCatching { documents.grantedUris() }.getOrNull() }
                ?: return@launch
            _state.update { if (it.grantedFiles == granted) it else it.copy(grantedFiles = granted) }
        }
    }

    fun removePendingFile(file: LinkedFile) {
        _state.update { it.copy(pendingFiles = it.pendingFiles - file) }
        releaseUnlinked()
    }

    /**
     * Take [file] off every message of chat [rootId], all branches, so the model
     * cannot reach it; the file itself is left alone. Allowed mid-reply: the
     * stream only ever writes its own node.
     */
    fun unlinkFile(rootId: String, file: LinkedFile) {
        val current = _state.value.mappings
        var next = current
        for (node in current.values) {
            if (node.root != rootId) continue
            val files = node.linkedFiles()
            if (files.none { it.uri == file.uri }) continue
            next = MessageTree.updateContent(next, node.id, { it }, metadata = { m ->
                LinkedFileStore.writeInto(files.filterNot { it.uri == file.uri }, m)
            })
        }
        if (next === current) return
        _state.update { it.copy(mappings = next) }
        persist()
        releaseUnlinked()
    }

    /** For the built-in viewer; null when the file cannot be read. */
    suspend fun readFile(file: LinkedFile): String? = withContext(Dispatchers.IO) {
        runCatching {
            val bytes = documents.read(file.uri, PREVIEW_BYTES)
            val body = String(bytes, 0, minOf(bytes.size, PREVIEW_BYTES), Charsets.UTF_8)
            if (bytes.size > PREVIEW_BYTES) "$body\n\n${text(R.string.attachment_truncated)}" else body
        }.getOrNull()
    }

    /** Persisted grants are capped per app, so a file nothing links gives its grant back. */
    private fun releaseUnlinked() {
        val s = _state.value
        val kept = s.mappings.values.flatMapTo(HashSet()) { node -> node.linkedFiles().map { it.uri } }
        s.pendingFiles.mapTo(kept) { it.uri }
        viewModelScope.launch {
            withContext(Dispatchers.IO) { runCatching { documents.releaseExcept(kept) } }
            refreshGrants()
        }
    }

    /** Copy a stored attachment out to a user-picked [uri]. */
    fun saveAttachment(attachment: Attachment, uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val source = File(attachment.path)
                if (!source.isFile) error(text(R.string.error_file_gone))
                fileStore.write(uri, source)
            }.onFailure { failure ->
                // The picker already created the document, so a failed write
                // would otherwise leave an empty file behind.
                fileStore.discard(uri)
                _state.update { it.copy(error = text(R.string.error_save_failed, failure.message)) }
            }
        }
    }

    /**
     * Regenerate an assistant reply or a compaction card as a new sibling
     * branch (mirrors message-menu.tsx).
     */
    fun regenerate(messageId: String) {
        if (_state.value.busy) return
        val node = _state.value.mappings[messageId] ?: return
        val responseId = UUID.randomUUID().toString()
        val metadata = if (Compaction.isCompaction(node)) Compaction.mark(emptyMap()) else emptyMap()
        priorChild = node.parent?.let { _state.value.mappings[it]?.child }
        val next = MessageTree.branchNode(_state.value.mappings, messageId, responseId, "", metadata)
        if (next === _state.value.mappings) return
        _state.update { it.copy(mappings = next) }
        startStream(node.root, responseId)
    }

    /** The branch a card being written replaced, shown again if the card is dropped. */
    private var priorChild: String? = null

    /** Ask the model for a compaction card at the end of the active thread. */
    fun compact() {
        if (_state.value.busy) return
        val id = UUID.randomUUID().toString()
        val (rootId, next) = appendCompaction(id, "") ?: return
        priorChild = null
        _state.update { it.copy(mappings = next) }
        startStream(rootId, id)
    }

    /** Add a compaction card the user wrote at the end of the active thread. */
    fun writeCompaction(content: String) {
        val text = content.trim()
        if (text.isEmpty()) return
        mutateTree { appendCompaction(UUID.randomUUID().toString(), text)?.second ?: it }
    }

    /** Null when there is nothing a card could stand in for. */
    private fun appendCompaction(id: String, content: String): Pair<String, Mappings>? {
        val state = _state.value
        val rootId = state.root ?: return null
        val tail = MessageTree.getConversation(state.mappings, rootId).last()
        if (tail.id == rootId || Compaction.isCompaction(tail)) return null
        val next = MessageTree.addNode(
            state.mappings, id, "user", content, rootId, tail.id, metadata = Compaction.mark(emptyMap()),
        )
        return if (next === state.mappings) null else rootId to next
    }

    /** Revise a user message: branch a new version and regenerate the reply. */
    fun revise(messageId: String, content: String, attachments: List<Attachment>, prefill: String) {
        val text = content.trim()
        val node = _state.value.mappings[messageId] ?: return
        val files = node.linkedFiles()
        if (_state.value.busy || (text.isEmpty() && attachments.isEmpty() && files.isEmpty())) return
        val userId = UUID.randomUUID().toString()
        // The branch carries whatever survived the dialog; files it still shares
        // with the original are left alone, since the original still names them.
        var next = MessageTree.branchNode(
            _state.value.mappings, messageId, userId, text,
            metadata = Prefill.writeInto(prefill.trim(), LinkedFileStore.writeInto(files, emptyMap())),
            attachments = attachments,
        )
        if (next === _state.value.mappings) return
        val responseId = UUID.randomUUID().toString()
        next = MessageTree.addNode(next, responseId, "assistant", "", node.root, userId)
        _state.update { it.copy(mappings = next) }
        startStream(node.root, responseId)
    }

    /**
     * Edit a message's content and attachments in place without regenerating.
     * [calls] replaces an assistant reply's tool calls, keeping only those whose
     * markers survived the edit; null leaves them be.
     */
    fun editMessage(
        messageId: String,
        content: String,
        attachments: List<Attachment>,
        calls: ToolCalls?,
        prefill: String,
    ) {
        val before = _state.value.mappings
        val text = content.trim()
        val kept = calls?.let { ToolText.retain(it, text) }
        mutateTree {
            MessageTree.updateContent(
                it,
                messageId,
                { text },
                metadata = { m ->
                    // Only a user message carries one; an assistant reply's is always empty.
                    Prefill.writeInto(prefill.trim(), kept?.let { k -> ToolCallStore.writeInto(k, m) } ?: m)
                },
                attachments = attachments,
            )
        }
        pruneOrphans(before, _state.value.mappings)
    }

    /** Delete a message and everything below it. */
    fun deleteMessage(messageId: String) = deleteSubtree(messageId)

    /**
     * Remove [id] and its descendants. When that takes the active conversation
     * with it — either because [id] *is* the active root, or because the whole
     * thread went with it — fall back to the most recent one left. Both cases
     * reduce to "the active root is no longer in the tree", so conversation and
     * message deletion are the same operation.
     */
    private fun deleteSubtree(id: String) {
        if (_state.value.busy) return
        val current = _state.value.mappings
        val next = MessageTree.deleteNode(current, id)
        if (next === current) return
        pruneOrphans(current, next)
        val active = _state.value.root
        val root = if (active != null && active !in next) {
            ChatList.mostRecent(next)?.id
        } else {
            active
        }
        _state.update { it.copy(mappings = next, root = root) }
        persist()
        releaseUnlinked()
    }

    /**
     * Delete attachment files that [before] named and [after] no longer does.
     * Nothing else owns them, so they would otherwise sit in filesDir forever.
     * Branches share their original's files, hence the comparison by path
     * against everything that survives rather than per node.
     */
    private fun pruneOrphans(before: Mappings, after: Mappings) {
        // Only a node that was removed or replaced can have let go of a file.
        val candidates = before.values
            .filter { after[it.id] !== it }
            .flatMap { it.attachments }
        if (candidates.isEmpty()) return
        val kept = after.values.flatMapTo(HashSet()) { node -> node.attachments.map { it.path } }
        val removable = candidates
            .filterNot { it.path in kept }
            .distinctBy { it.path }
        if (removable.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) { attachmentStore.delete(removable) }
    }

    /** Switch to the previous sibling branch under [parentId]. */
    fun prevBranch(parentId: String) = mutateTree { MessageTree.lastChild(it, parentId) }

    /** Switch to the next sibling branch under [parentId]. */
    fun nextBranch(parentId: String) = mutateTree { MessageTree.nextChild(it, parentId) }

    private fun startStream(rootId: String, responseId: String) {
        titler.cancel()
        val s = _state.value.settings
        // A chat in use belongs in the main list, and the drawer has to show it there.
        if (ChatList.isArchived(_state.value.mappings[rootId])) {
            _state.update {
                it.copy(mappings = ChatList.setArchived(it.mappings, rootId, false), showArchive = false)
            }
        }
        _state.update { it.copy(busy = true, error = null, streamingId = responseId) }
        _streaming.value = StreamingText(responseId, retries = s.retry.retries)
        persist()
        val thread = MessageTree.getConversation(_state.value.mappings, rootId)
        // A card is written from the thread before it, with nothing but the ask.
        val compacting = Compaction.isCompaction(_state.value.mappings[responseId])
        val conversation = if (compacting) {
            Compaction.request(thread.takeWhile { it.id != responseId })
        } else {
            Compaction.context(thread)
        }
        val servers = if (compacting) emptyList() else settingsController.mcpServers.value
        // The whole thread: a file linked before the latest card is still the chat's.
        val fileTools = if (FileTools.name in s.enabledTools && !compacting) {
            FileTools.of(LinkedFileStore.inThread(thread), documents)
        } else {
            emptyList()
        }
        val webSearch = if (WebSearch.name in s.enabledTools && !compacting) {
            WebSearch.of(WebSearch.active(settingsController.searchEngines.value, s.searchEngine), s.allowCleartext)
        } else {
            emptyList()
        }
        val builtIns = if (compacting) emptyList() else Tools.enabled(s.enabledTools) + webSearch
        // What "Don't ask again" changes for each tool that asks.
        askTargets = buildMap {
            builtIns.filter { it.name in s.askTools }.forEach { put(it.name, AskTarget.Switch(it.name)) }
            if (FileTools.name in s.askTools) fileTools.forEach { put(it.name, AskTarget.Switch(FileTools.name)) }
            Mcp.asking(servers, s.allowCleartext).forEach { (name, owner) ->
                put(name, AskTarget.Server(owner.first, owner.second))
            }
        }
        GenerationService.start(getApplication())
        val global = _state.value.endpointModels.thinking(s.model, s.thinking)
        val thinking = ChatThinking.effective(_state.value.mappings[rootId], global)
        val config = OpenAiClient.Config(
            s.baseURL, s.apiKey, s.model, thinking, s.sampling, s.replayReasoning, s.toolCallLimit,
        )
        val tools = builtIns + Mcp.tools(servers, s.allowCleartext, mcp) + fileTools
        val done = CompletableDeferred<Boolean>().also { replyDone = it }
        // Ahead of the reply, so a single-slot server reads the shared thread once, for both.
        val titleSent = if (compacting || !s.autoTitle) null else titler.request(rootId, responseId, config, tools, conversation, done)
        var failed = false
        stream.start(
            config = config,
            conversation = conversation,
            tools = tools,
            ask = askTargets.keys,
            // Read off the message being answered, so a regenerated reply starts the same way.
            prefill = if (compacting) "" else Prefill.of(_state.value.mappings[responseId]?.parent?.let { _state.value.mappings[it] }),
            // Sent at the same moment, the reply usually got there first and the
            // title then waited out the whole reply on a single-slot server.
            after = titleSent,
            retry = s.retry,
            onUpdate = { update ->
                // A reply waiting on the user holds no socket, so it needs no service;
                // approving happens in the app, which may then start it again.
                val waiting = update.awaiting
                if (waiting != null && _streaming.value?.id == responseId) {
                    if (waiting.isEmpty()) GenerationService.start(getApplication()) else GenerationService.stop()
                }
                _streaming.update { live ->
                    // Guards against a tick from a superseded job.
                    if (live?.id != responseId) {
                        live
                    } else {
                        live.copy(
                            text = update.content ?: live.text,
                            reasoning = update.reasoning ?: live.reasoning,
                            calls = update.calls ?: live.calls,
                            awaiting = update.awaiting ?: live.awaiting,
                            retry = update.retry ?: live.retry,
                            retryReason = if (update.retry != null) update.retryCause?.userMessage() else live.retryReason,
                        )
                    }
                }
            },
            onError = { e ->
                failed = true
                _state.update { it.copy(error = e.userMessage()) }
            },
            onFinish = {
                done.complete(!failed)
                finishStreaming(completed = !failed)
            },
        )
    }

    /**
     * Written past the busy guard, since it usually lands mid-reply; the reply
     * only ever commits its own node, so the root's metadata is safe to change.
     */
    private fun applyTitle(rootId: String, title: String) {
        val current = _state.value.mappings
        // The user may have named or deleted the chat meanwhile.
        if (!ChatTitles.untitled(current[rootId])) return
        val next = MessageTree.updateContent(current, rootId, { it }, { m -> m + ("title" to title) })
        _state.update { it.copy(mappings = next) }
        persist()
    }

    /**
     * Decides calls waiting for approval. [always] also stops asking about
     * their tools, here and in Settings, and lets their other waiting calls run.
     */
    fun approveTools(ids: List<String>, allow: Boolean, always: Boolean) {
        val decided = ids.toMutableSet()
        if (allow && always) {
            val waiting = stream.awaitingCalls()
            val names = waiting.filter { it.id in ids }.mapTo(HashSet()) { it.name }
            waiting.filter { it.name in names }.mapTo(decided) { it.id }
            stream.stopAsking(names)
            val targets = names.mapNotNull { askTargets[it] }.toSet()
            viewModelScope.launch {
                for (target in targets) {
                    when (target) {
                        is AskTarget.Switch -> settingsController.stopAsking(target.name)
                        is AskTarget.Server -> settingsController.trustTool(target.server, target.tool)
                    }
                }
            }
        }
        decided.forEach { stream.resolve(it, allow) }
    }

    fun stop() {
        // `onFinish` dies with the job, so the commit happens here instead.
        stream.cancel()
        replyDone?.complete(false)
        finishStreaming(completed = false)
    }

    /** [completed] is false for an error or a Stop, which a reply survives and a card does not. */
    private fun finishStreaming(completed: Boolean = true) {
        GenerationService.stop()
        if (!_state.value.busy) return
        // Commit the accumulated reply into the tree in a single map write, then
        // persist once (per-token writes were intentionally suppressed above).
        val id = _state.value.streamingId
        val text = stream.committedText()
        val stats = stream.finalStats()
        val calls = stream.committedCalls()
        val current = _state.value.mappings
        val committed = when {
            id == null -> current
            Compaction.isCompaction(current[id]) -> {
                // The card is the summary alone: it is replayed as a user turn,
                // where a trace would read as the user's own words.
                val summary = Reasoning.split(text).first.orEmpty().trim()
                // A cut-off summary would silently drop whatever it never got to,
                // so only a finished one is kept; the branch shown before comes back.
                if (!completed || summary.isEmpty()) {
                    val parent = current[id]?.parent
                    val restored = MessageTree.deleteNode(current, id)
                    val previous = priorChild?.takeIf { it in restored }
                    if (parent != null && previous != null) MessageTree.setChild(restored, parent, previous) else restored
                } else {
                    // Counted against the summary as kept, as a reply's is against its body.
                    MessageTree.updateContent(current, id, { summary }, metadata = {
                        stats.copy(chars = summary.length).writeInto(it)
                    })
                }
            }
            // The anchor the count is read against later: an edit moves the body
            // away from the length that was counted, and the comparison is all a
            // qualified figure needs.
            else -> {
                val counted = stats.copy(chars = text.length)
                MessageTree.updateContent(current, id, { text }, metadata = {
                    counted.writeInto(ToolCallStore.writeInto(calls, it))
                })
            }
        }
        _state.update { it.copy(mappings = committed, busy = false, streamingId = null) }
        _streaming.value = null
        stream.reset()
        persist()
    }

    override fun onCleared() {
        // The stream dies with viewModelScope, and `onFinish` with it.
        GenerationService.stop()
    }

    private fun persist() {
        // Non-blocking: hand the latest snapshot to the single-consumer save
        // loop. The repository writes only the diff, and skips the DB entirely
        // when nothing changed.
        saveRequests.trySend(_state.value.mappings)
    }

    private companion object {
        const val PREVIEW_BYTES = 256 * 1024
    }
}

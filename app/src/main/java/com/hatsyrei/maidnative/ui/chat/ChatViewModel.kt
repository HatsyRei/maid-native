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
import com.hatsyrei.maidnative.data.prefs.AppLocale
import com.hatsyrei.maidnative.data.prefs.SecretUnavailableException
import com.hatsyrei.maidnative.data.prefs.SettingsRepository
import com.hatsyrei.maidnative.data.remote.EndpointScanner
import com.hatsyrei.maidnative.data.remote.Endpoints
import com.hatsyrei.maidnative.data.remote.HttpStatusException
import com.hatsyrei.maidnative.data.remote.McpClient
import com.hatsyrei.maidnative.data.remote.NoLocalAddressException
import com.hatsyrei.maidnative.data.remote.OpenAiClient
import com.hatsyrei.maidnative.data.store.AttachmentStore
import com.hatsyrei.maidnative.data.store.AvatarStore
import com.hatsyrei.maidnative.data.store.ConversationFileStore
import com.hatsyrei.maidnative.data.store.LinkedDocuments
import com.hatsyrei.maidnative.data.store.MessageStore
import com.hatsyrei.maidnative.data.store.NameplateStore
import com.hatsyrei.maidnative.domain.Attachment
import com.hatsyrei.maidnative.domain.ChatTitles
import com.hatsyrei.maidnative.domain.Compaction
import com.hatsyrei.maidnative.domain.ContextLimit
import com.hatsyrei.maidnative.domain.ConversationDefaults
import com.hatsyrei.maidnative.domain.Modalities
import com.hatsyrei.maidnative.domain.Prefill
import com.hatsyrei.maidnative.domain.PromptPreset
import com.hatsyrei.maidnative.domain.Reasoning
import com.hatsyrei.maidnative.domain.Sampling
import com.hatsyrei.maidnative.domain.tools.FileTools
import com.hatsyrei.maidnative.domain.tools.LinkedFile
import com.hatsyrei.maidnative.domain.tools.LinkedFileStore
import com.hatsyrei.maidnative.domain.tools.Mcp
import com.hatsyrei.maidnative.domain.tools.McpException
import com.hatsyrei.maidnative.domain.tools.McpServer
import com.hatsyrei.maidnative.domain.tools.McpToolInfo
import com.hatsyrei.maidnative.domain.tools.RunJavaScript
import com.hatsyrei.maidnative.domain.tools.SearchEngine
import com.hatsyrei.maidnative.domain.tools.Tool
import com.hatsyrei.maidnative.domain.tools.ToolCallStore
import com.hatsyrei.maidnative.domain.tools.ToolCalls
import com.hatsyrei.maidnative.domain.tools.ToolPolicy
import com.hatsyrei.maidnative.domain.tools.ToolText
import com.hatsyrei.maidnative.domain.tools.Tools
import com.hatsyrei.maidnative.domain.tools.WebSearch
import com.hatsyrei.maidnative.domain.tools.linkedFiles
import com.hatsyrei.maidnative.domain.tree.Mappings
import com.hatsyrei.maidnative.domain.tree.MessageNode
import com.hatsyrei.maidnative.domain.tree.MessageTree
import com.hatsyrei.maidnative.domain.tree.validateMappings
import com.hatsyrei.maidnative.ui.theme.ThemeSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.consumeAsFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.UUID

@Immutable
data class ChatUiState(
    val mappings: Mappings = LinkedHashMap(),
    val root: String? = null,
    val models: List<String> = emptyList(),
    val modalities: Map<String, Modalities> = emptyMap(),
    val pendingAttachments: List<Attachment> = emptyList(),
    /** Linked on the next message; the grant is already held. */
    val pendingFiles: List<LinkedFile> = emptyList(),
    /** URIs of linked files the app still holds a grant for; null until first read. */
    val grantedFiles: Set<String>? = null,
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
) {
    /**
     * Visible conversation = active thread from root, skipping the system node.
     * A streaming reply stays empty in the tree until the stream ends or is
     * stopped, then is written exactly once.
     */
    val conversation: List<MessageNode>
        get() = root?.let { MessageTree.getConversation(mappings, it).drop(1) } ?: emptyList()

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
     * Capabilities of the model that would receive the next message. Absent
     * from the map means the endpoint never described it, which stays UNKNOWN
     * rather than becoming a denial.
     */
    val activeModalities: Modalities
        get() = modalities[settings.model] ?: Modalities.UNKNOWN
}

/**
 * The reply in flight for node [id]. [text] is the reply only; the trace is
 * carried separately in [reasoning], so nothing has to re-split it per token.
 */
@Immutable
data class StreamingText(
    val id: String,
    val text: String = "",
    val reasoning: String = "",
    val calls: ToolCalls = emptyMap(),
    /** Ids of the calls waiting for the user's approval. */
    val awaiting: Set<String> = emptySet(),
)

class ChatViewModel(app: Application) : AndroidViewModel(app) {

    private val settingsRepo = SettingsRepository(app)
    private val client = OpenAiClient()
    private val mcp = McpClient()
    private val repo = MessageRepository(MaidDatabase.get(app).messageDao())
    private val fileStore = ConversationFileStore(app.contentResolver)
    private val nameplateStore = NameplateStore(app)
    private val avatarStore = AvatarStore(app)
    private val attachmentStore = AttachmentStore(app)
    private val documents = LinkedDocuments(app.contentResolver)
    private val legacyFile = File(app.filesDir, "messages.json")

    // Below Android 13 the application context keeps the system language.
    private fun text(@StringRes id: Int, vararg args: Any?): String =
        AppLocale.wrap(getApplication()).getString(id, *args)

    // Library messages (DNS, sockets, TLS) are passed through as worded.
    private fun Throwable.userMessage(): String? = when (this) {
        is HttpStatusException -> when {
            code != null && detail != null -> text(R.string.error_http_status_detail, code, detail)
            code != null -> text(R.string.error_http_status, code)
            else -> text(R.string.error_request_failed)
        }
        is NoLocalAddressException -> text(R.string.error_scan_no_address)
        else -> message
    }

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

    /** Saved endpoints, kept out of [state] since only Settings reads them. */
    val presets: StateFlow<List<SettingsRepository.EndpointPreset>> = settingsRepo.presets
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Kept out of [state] for the same reason as [presets]; a reply reads it when it starts. */
    val mcpServers: StateFlow<List<McpServer>> = settingsRepo.mcpServers
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Kept out of [state] for the same reason as [mcpServers]. */
    val searchEngines: StateFlow<List<SearchEngine>> = settingsRepo.searchEngines
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Saved system prompts, read by Settings and by the chat's system prompt card. */
    val promptPresets: StateFlow<List<PromptPreset>> = settingsRepo.promptPresets
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val stream = StreamController(viewModelScope, client)

    // At most one title request, so a new reply never queues behind one on a single-slot server.
    private var titleJob: Job? = null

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
            val roots = MessageTree.getRoots(loaded)
            // Reopen whatever chat the last session ended on; fall back to the
            // first conversation if it has since been deleted.
            val remembered = settingsRepo.activeChat.first()
            val root = roots.firstOrNull { it.id == remembered }?.id ?: roots.firstOrNull()?.id
            _state.update { it.copy(mappings = loaded, root = root) }
            withContext(Dispatchers.IO) {
                // Pending files are read back from state, not `loaded`: a pick
                // that beat the load home would otherwise be swept out of it.
                val referenced = loaded.values
                    .flatMapTo(HashSet()) { node -> node.attachments.map { it.path } }
                _state.value.pendingAttachments.mapTo(referenced) { it.path }
                attachmentStore.sweep(referenced)
            }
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
                if (cleartextBlocked(s.baseURL)) {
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
                    // Auto-select first model if none valid (mirrors open-ai.tsx).
                    if (ids.isNotEmpty() && (current.isEmpty() || !ids.contains(current))) {
                        setModel(ids.first())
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
     * True when [url] is plain HTTP and the user has not allowed that.
     *
     * Consulted only where an endpoint is contacted: [refreshModels] and
     * [listMcpTools] (requests leave out such MCP servers' tools the same way).
     * Configuring an endpoint — typing one,
     * applying a preset, adopting a scan result — is always allowed to succeed,
     * so the app never silently discards a URL the user asked for; the refusal
     * lands once, at the point the endpoint is actually contacted, where the
     * warning can name the fix.
     */
    private fun cleartextBlocked(url: String): Boolean =
        Endpoints.isCleartext(url) && !_state.value.settings.allowCleartext

    fun setBaseURL(value: String) = viewModelScope.launch {
        // `error` is deliberately left alone: the endpoint change triggers a
        // model fetch whose result owns it, and clearing it here would race
        // that fetch and could swallow its warning.
        val dropped = settingsRepo.setBaseURL(value.trim()) ?: return@launch
        _state.update {
            it.copy(
                credentialNotice = text(R.string.notice_key_cleared_moved, dropped),
            )
        }
    }

    // A key that cannot be encrypted is not stored at all. Keeping the
    // plaintext instead would leave the user believing it is protected.
    fun setApiKey(value: String) =
        viewModelScope.launch { guardCredentials { settingsRepo.setApiKey(value) } }

    /** The settings collector refetches (or blocks) the models once the write lands. */
    fun setAllowCleartext(enabled: Boolean) =
        viewModelScope.launch { settingsRepo.setAllowCleartext(enabled) }

    fun setModel(value: String) = viewModelScope.launch { settingsRepo.setModel(value) }
    fun setReasoning(enabled: Boolean) = viewModelScope.launch { settingsRepo.setReasoning(enabled) }
    fun setSampling(value: Sampling) = viewModelScope.launch { settingsRepo.setSampling(value) }
    fun setToolPolicies(policies: Map<String, ToolPolicy>) =
        viewModelScope.launch { settingsRepo.setToolPolicies(policies) }

    fun setSearchEngines(engines: List<SearchEngine>, active: String) =
        viewModelScope.launch { settingsRepo.setSearchEngines(engines, active) }

    fun setMcpServers(servers: List<McpServer>) =
        viewModelScope.launch { guardCredentials { settingsRepo.setMcpServers(servers) } }

    /**
     * For the server dialog, which shows what failed; throws rather than reporting through [state].
     * A plain HTTP server is refused here just as [refreshModels] refuses the chat endpoint.
     */
    suspend fun listMcpTools(url: String, token: String): List<McpToolInfo> {
        if (cleartextBlocked(url)) throw McpException(text(R.string.mcp_url_cleartext_blocked))
        return mcp.listTools(url, token)
    }

    fun setExportMedia(enabled: Boolean) = viewModelScope.launch { settingsRepo.setExportMedia(enabled) }
    fun setAutoTitle(enabled: Boolean) = viewModelScope.launch { settingsRepo.setAutoTitle(enabled) }

    fun setAutoScroll(enabled: Boolean) = viewModelScope.launch { settingsRepo.setAutoScroll(enabled) }
    fun setAccentColor(argb: Int) = viewModelScope.launch { settingsRepo.setAccentColor(argb) }
    fun setTintSurfaces(enabled: Boolean) = viewModelScope.launch { settingsRepo.setTintSurfaces(enabled) }
    fun setAvatarSize(dp: Int) = viewModelScope.launch { settingsRepo.setAvatarSize(dp) }
    fun setUserName(value: String) = viewModelScope.launch { settingsRepo.setUserName(value) }
    fun setAssistantName(value: String) = viewModelScope.launch { settingsRepo.setAssistantName(value) }
    fun setNameplate(value: String) = viewModelScope.launch { settingsRepo.setNameplate(value) }
    fun setDefaultSystemPrompt(value: String) = viewModelScope.launch { settingsRepo.setSystemPrompt(value) }
    fun savePromptPreset(id: String?, name: String, text: String) =
        viewModelScope.launch { settingsRepo.savePromptPreset(id, name, text) }
    fun deletePromptPreset(id: String) = viewModelScope.launch { settingsRepo.deletePromptPreset(id) }

    fun savePreset(name: String, baseURL: String, apiKey: String) =
        viewModelScope.launch { guardCredentials { settingsRepo.savePreset(name, baseURL, apiKey) } }

    fun applyPreset(preset: SettingsRepository.EndpointPreset) = viewModelScope.launch {
        if (!preset.keyReadable) {
            _state.update {
                it.copy(
                    credentialNotice = text(R.string.notice_preset_key_unreadable, preset.name),
                )
            }
            return@launch
        }
        guardCredentials { settingsRepo.applyPreset(preset) }
    }

    fun renamePreset(id: String, name: String) =
        viewModelScope.launch { guardCredentials { settingsRepo.renamePreset(id, name) } }

    fun deletePreset(id: String) =
        viewModelScope.launch { guardCredentials { settingsRepo.deletePreset(id) } }

    /**
     * Runs a credential write, which fails as a unit if the Keystore is
     * unavailable. Nothing is persisted in that case.
     */
    private suspend fun guardCredentials(block: suspend () -> Unit) {
        runCatching { block() }
            .onSuccess { _state.update { it.copy(credentialNotice = null) } }
            .onFailure { failure -> _state.update { it.copy(credentialNotice = failure.notice()) } }
    }

    private fun Throwable.notice(): String = when (this) {
        is SecretUnavailableException -> message ?: text(R.string.notice_key_insecure)
        else -> text(R.string.notice_key_save_failed, message ?: this::class.java.simpleName)
    }

    /** Copies the picked image into app storage, then selects it. */
    fun importNameplate(uri: Uri) = viewModelScope.launch {
        val imported = withContext(Dispatchers.IO) {
            runCatching { nameplateStore.import(uri) }.getOrDefault(false)
        }
        if (imported) {
            settingsRepo.setCustomNameplate(System.currentTimeMillis())
        } else {
            _state.update { it.copy(error = text(R.string.error_image_load)) }
        }
    }

    /** Copies the picked image into app storage as [role]'s profile picture. */
    fun importAvatar(role: AvatarStore.Role, uri: Uri) = viewModelScope.launch {
        val imported = withContext(Dispatchers.IO) {
            runCatching { avatarStore.import(role, uri) }.getOrDefault(false)
        }
        if (imported) {
            settingsRepo.setAvatar(role, System.currentTimeMillis())
        } else {
            _state.update { it.copy(error = text(R.string.error_image_load)) }
        }
    }

    fun removeAvatar(role: AvatarStore.Role) = viewModelScope.launch {
        withContext(Dispatchers.IO) { avatarStore.delete(role) }
        settingsRepo.setAvatar(role, 0L)
    }

    /** Clear transient scan state so re-entering Settings shows a fresh scan button. */
    fun resetScan() {
        _state.update { it.copy(scanning = false, foundURL = null) }
    }

    /**
     * Sweep the local subnet for an OpenAI-compatible endpoint on [port] and
     * adopt the first match. The options are persisted first so the scan dialog
     * reopens with the same choice. On success the endpoint is saved
     * automatically, which triggers model loading via the settings collector.
     *
     * The probes carry no credentials ([EndpointScanner] builds a bare GET), so
     * the sweep itself discloses nothing to the hosts it touches. A result is
     * adopted even when plain HTTP is not allowed: the endpoint is still the
     * right one, and the model fetch that follows explains what to turn on.
     */
    fun scanEndpoint(port: Int, prefixLength: Int) {
        if (_state.value.scanning) return
        _state.update { it.copy(scanning = true, foundURL = null, error = null) }
        viewModelScope.launch {
            settingsRepo.setScanOptions(port, prefixLength)
            val found = withContext(Dispatchers.IO) {
                runCatching { EndpointScanner.scanForEndpoint(port, prefixLength) }
            }
            found.onSuccess { url ->
                if (url != null) {
                    _state.update { it.copy(foundURL = url) }
                    // Triggers refreshModels via the settings collector. Any key
                    // bound to the previous endpoint is dropped by the write, so
                    // that fetch cannot carry it to whichever host won the race.
                    val dropped = settingsRepo.setBaseURL(url)
                    if (dropped != null) {
                        _state.update {
                            it.copy(
                                credentialNotice = text(R.string.notice_key_cleared_scan, dropped),
                            )
                        }
                    }
                } else {
                    _state.update {
                        it.copy(
                            error = text(R.string.error_scan_none, port, prefixLength),
                        )
                    }
                }
            }.onFailure { failure ->
                _state.update { it.copy(error = failure.userMessage()) }
            }
            _state.update { it.copy(scanning = false) }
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
        _state.update { it.copy(mappings = addSystemRoot(it.mappings, rootId), root = rootId) }
        persist()
    }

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

    fun dismissError() = _state.update { it.copy(error = null) }

    /** Hide chat [rootId]'s context warning until it reaches a level above [level]. */
    fun dismissContextWarning(rootId: String, level: Int) =
        _state.update { it.copy(dismissedWarnings = it.dismissedWarnings + (rootId to level)) }

    /** Delete an entire conversation (root + descendants). */
    fun deleteChat(rootId: String) = deleteSubtree(rootId)

    /**
     * Suggested export filename for a conversation: its title + `.json`, matching
     * the RN app (`${title || "New Chat"}.json`). Only path separators are
     * stripped so titles like "Steampunk D&D" survive intact.
     */
    fun exportFileName(rootId: String): String {
        val title = _state.value.mappings[rootId]?.metadata?.get("title") as? String
        val safe = (title?.trim().orEmpty().ifEmpty { ConversationDefaults.CHAT_TITLE }).replace('/', '_')
        return "$safe.json"
    }

    /** Write a single conversation (root + descendants) to [uri] as JSON. */
    fun exportConversation(rootId: String, uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val nodes = _state.value.mappings.values.filter { it.root == rootId }
                if (nodes.isEmpty()) error(text(R.string.error_conversation_empty))
                val media = _state.value.settings.exportMedia
                fileStore.write(
                    uri,
                    MessageStore.encodeExport(nodes) { attachmentStore.exportRecord(it, media) },
                )
            }.onFailure { failure ->
                _state.update { it.copy(error = text(R.string.error_export_failed, failure.message)) }
            }
        }
    }

    /**
     * Back up every conversation into the user-picked directory [treeUri], one
     * `<title>.json` file per root (mirrors the RN "backup all chats" action).
     */
    fun backupAllChats(treeUri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val snapshot = _state.value.mappings
                val media = _state.value.settings.exportMedia
                val byRoot = snapshot.values.groupBy { it.root }
                val files = MessageTree.getRoots(snapshot).asSequence().map { root ->
                    val nodes = byRoot[root.id].orEmpty()
                    exportFileName(root.id) to
                        MessageStore.encodeExport(nodes) { attachmentStore.exportRecord(it, media) }
                }
                fileStore.backup(treeUri, files)
            }.onFailure { failure ->
                _state.update { it.copy(error = text(R.string.error_backup_failed, failure.message)) }
            }
        }
    }

    /**
     * Import one or more conversation files, mirroring the RN `loadMappings`:
     * each file is parsed, validated, then merged into the store **by original
     * id** (so re-importing the same export is idempotent rather than creating
     * duplicates). The active conversation is left unchanged.
     */
    fun importConversations(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            val before = _state.value.mappings
            val merged = withContext(Dispatchers.IO) {
                val next = LinkedHashMap(before)
                for (uri in uris) {
                    val _ = runCatching {
                        val text = fileStore.read(uri)
                        val parsed = LinkedHashMap<String, MessageNode>()
                        for (node in MessageStore.decodeExport(text, attachmentStore::importRecord)) {
                            parsed[node.id] = node
                        }
                        next.putAll(validateMappings(parsed))
                    }
                }
                next
            }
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
    fun attach(uri: Uri, kind: Attachment.Kind) {
        viewModelScope.launch {
            when (val result = withContext(Dispatchers.IO) { attachmentStore.import(uri, kind) }) {
                is AttachmentStore.ImportResult.Failure ->
                    _state.update { it.copy(error = result.reason) }
                is AttachmentStore.ImportResult.Success ->
                    _state.update {
                        it.copy(pendingAttachments = it.pendingAttachments + result.attachment, error = null)
                    }
            }
        }
    }

    fun removeAttachment(attachment: Attachment) {
        _state.update { it.copy(pendingAttachments = it.pendingAttachments - attachment) }
        viewModelScope.launch(Dispatchers.IO) { attachmentStore.delete(listOf(attachment)) }
    }

    /** Keep access to a picked document and stage it on the next message. */
    fun linkFile(uri: Uri, created: Boolean) {
        viewModelScope.launch {
            val file = withContext(Dispatchers.IO) { runCatching { documents.link(uri, created) } }.getOrElse { failure ->
                _state.update { it.copy(error = text(R.string.error_link_failed, failure.message)) }
                return@launch
            }
            _state.update { s ->
                if (s.pendingFiles.any { it.uri == file.uri }) s else s.copy(pendingFiles = s.pendingFiles + file, error = null)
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
     * thread went with it — fall back to the first remaining root. Both cases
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
            MessageTree.getRoots(next).firstOrNull()?.id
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
        titleJob?.cancel()
        val s = _state.value.settings
        _state.update { it.copy(busy = true, error = null, streamingId = responseId) }
        _streaming.value = StreamingText(responseId)
        persist()
        val thread = MessageTree.getConversation(_state.value.mappings, rootId)
        // A card is written from the thread before it, with nothing but the ask.
        val compacting = Compaction.isCompaction(_state.value.mappings[responseId])
        val conversation = if (compacting) {
            Compaction.request(thread.takeWhile { it.id != responseId })
        } else {
            Compaction.context(thread)
        }
        val servers = if (compacting) emptyList() else mcpServers.value
        // The whole thread: a file linked before the latest card is still the chat's.
        val fileTools = if (FileTools.name in s.enabledTools && !compacting) {
            FileTools.of(LinkedFileStore.inThread(thread), documents)
        } else {
            emptyList()
        }
        val webSearch = if (WebSearch.name in s.enabledTools && !compacting) {
            WebSearch.of(WebSearch.active(searchEngines.value, s.searchEngine), s.allowCleartext)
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
        val config = OpenAiClient.Config(s.baseURL, s.apiKey, s.model, s.reasoning, s.sampling)
        val tools = builtIns + Mcp.tools(servers, s.allowCleartext, mcp) + fileTools
        val done = CompletableDeferred<Boolean>().also { replyDone = it }
        // Ahead of the reply, so a single-slot server reads the shared thread once, for both.
        val titleSent = if (compacting) null else requestTitle(rootId, responseId, config, tools, conversation, done)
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
     * Asks the model to name chat [rootId] if it is still untitled, alongside
     * reply [responseId]: first from the thread the reply answers, so the title
     * usually lands before the reply does, then, if that fails, once more with
     * the finished reply in the thread. Best effort: a failure leaves the
     * default title, and the next message tries again.
     *
     * [tools] are the reply's own, so both requests start exactly as it does.
     *
     * Returns what completes once the server has taken the first request (or
     * it failed), for the reply to wait on; null when no title is wanted.
     */
    private fun requestTitle(
        rootId: String,
        responseId: String,
        config: OpenAiClient.Config,
        tools: List<Tool>,
        conversation: List<MessageNode>,
        done: CompletableDeferred<Boolean>,
    ): Deferred<Unit>? {
        if (!_state.value.settings.autoTitle) return null
        if (!ChatTitles.untitled(_state.value.mappings[rootId])) return null
        // Thinking is turned off, as it would only delay a few words.
        val titleConfig = config.copy(reasoning = false)
        val sent = CompletableDeferred<Unit>()
        titleJob = viewModelScope.launch {
            val asked = ChatTitles.request(conversation.takeWhile { it.id != responseId })
            var title = try {
                generateTitle(titleConfig, asked, tools) { sent.complete(Unit) }
            } finally {
                sent.complete(Unit)
            }
            if (title == null) {
                if (!done.await() || !ChatTitles.untitled(_state.value.mappings[rootId])) return@launch
                title = generateTitle(
                    titleConfig,
                    ChatTitles.request(Compaction.context(MessageTree.getConversation(_state.value.mappings, rootId))),
                    tools,
                )
            }
            if (title != null) applyTitle(rootId, title)
        }
        return sent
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

    private suspend fun generateTitle(
        config: OpenAiClient.Config,
        request: List<MessageNode>,
        tools: List<Tool>,
        onOpen: () -> Unit = {},
    ): String? = withContext(Dispatchers.IO) {
        withTimeoutOrNull(TITLE_TIMEOUT_MS) { readTitle(config, request, tools, onOpen) }
    }

    private suspend fun readTitle(
        config: OpenAiClient.Config,
        request: List<MessageNode>,
        tools: List<Tool>,
        onOpen: () -> Unit,
    ): String? {
        val reply = StringBuilder()
        var failed = false
        // Tool calls are ignored: offering the tools only keeps the prompt identical.
        client.streamChat(config, request, tools, onAccepted = onOpen)
            .buffer(Channel.UNLIMITED)
            .catch { failed = true }
            .takeWhile { event ->
                if (event is OpenAiClient.StreamEvent.Text) {
                    when (val chunk = event.chunk) {
                        is Reasoning.Chunk.Reply -> reply.append(chunk.text)
                        is Reasoning.Chunk.Thought -> Unit
                        Reasoning.Chunk.Reclassify -> reply.setLength(0)
                    }
                }
                reply.length <= ChatTitles.MAX_REPLY
            }
            .collect()
        if (failed || reply.length > ChatTitles.MAX_REPLY) return null
        return ChatTitles.clean(reply.toString())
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
                        is AskTarget.Switch -> settingsRepo.stopAsking(target.name)
                        is AskTarget.Server -> guardCredentials {
                            settingsRepo.setMcpServers(
                                mcpServers.value.map {
                                    if (it.id == target.server) it.copy(trustedTools = it.trustedTools + target.tool) else it
                                },
                            )
                        }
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

        /** Generous, since a local server may have to read the whole chat again. */
        const val TITLE_TIMEOUT_MS = 120_000L
    }
}

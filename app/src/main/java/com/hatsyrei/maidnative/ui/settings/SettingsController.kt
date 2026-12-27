package com.hatsyrei.maidnative.ui.settings

import android.app.Application
import android.net.Uri
import androidx.annotation.StringRes
import com.hatsyrei.maidnative.R
import com.hatsyrei.maidnative.data.prefs.SecretUnavailableException
import com.hatsyrei.maidnative.data.prefs.SettingsRepository
import com.hatsyrei.maidnative.data.remote.EndpointScanner
import com.hatsyrei.maidnative.data.remote.Endpoints
import com.hatsyrei.maidnative.data.remote.McpClient
import com.hatsyrei.maidnative.data.remote.OpenAiClient
import com.hatsyrei.maidnative.data.remote.Retry
import com.hatsyrei.maidnative.data.store.AvatarStore
import com.hatsyrei.maidnative.data.store.NameplateStore
import com.hatsyrei.maidnative.domain.EndpointModels
import com.hatsyrei.maidnative.domain.Modalities
import com.hatsyrei.maidnative.domain.PromptPreset
import com.hatsyrei.maidnative.domain.Sampling
import com.hatsyrei.maidnative.domain.Thinking
import com.hatsyrei.maidnative.domain.tools.McpException
import com.hatsyrei.maidnative.domain.tools.McpServer
import com.hatsyrei.maidnative.domain.tools.McpToolInfo
import com.hatsyrei.maidnative.domain.tools.SearchEngine
import com.hatsyrei.maidnative.domain.tools.ToolPolicy
import com.hatsyrei.maidnative.ui.chat.ChatUiState
import com.hatsyrei.maidnative.ui.common.appString
import com.hatsyrei.maidnative.ui.common.userMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * What the Settings screen changes: stored settings and credentials, saved
 * presets, the endpoint scan and the profile images. Runs in the chat
 * ViewModel's [scope] and reports through its [state], as the chat reads the
 * same settings, errors and credential notices. The model list stays with the
 * chat, which owns it.
 */
internal class SettingsController(
    private val app: Application,
    private val scope: CoroutineScope,
    private val repo: SettingsRepository,
    private val state: MutableStateFlow<ChatUiState>,
    private val mcp: McpClient,
    private val client: OpenAiClient,
) {
    private val nameplateStore = NameplateStore(app)
    private val avatarStore = AvatarStore(app)

    private fun text(@StringRes id: Int, vararg args: Any?): String = app.appString(id, *args)

    /** Saved endpoints, kept out of [state] since only Settings reads them. */
    val presets: StateFlow<List<SettingsRepository.EndpointPreset>> = repo.presets
        .distinctUntilChanged()
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** Kept out of [state] for the same reason as [presets]; a reply reads it when it starts. */
    val mcpServers: StateFlow<List<McpServer>> = repo.mcpServers
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** Kept out of [state] for the same reason as [mcpServers]. */
    val searchEngines: StateFlow<List<SearchEngine>> = repo.searchEngines
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** Saved system prompts, read by Settings and by the chat's system prompt card. */
    val promptPresets: StateFlow<List<PromptPreset>> = repo.promptPresets
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    /**
     * True when [url] is plain HTTP and the user has not allowed that.
     *
     * Consulted only where an endpoint is contacted: [com.hatsyrei.maidnative.ui.chat.ChatViewModel.refreshModels] and
     * [listMcpTools] (requests leave out such MCP servers' tools the same way).
     * Configuring an endpoint — typing one,
     * applying a preset, adopting a scan result — is always allowed to succeed,
     * so the app never silently discards a URL the user asked for; the refusal
     * lands once, at the point the endpoint is actually contacted, where the
     * warning can name the fix.
     */
    fun cleartextBlocked(url: String): Boolean =
        Endpoints.isCleartext(url) && !state.value.settings.allowCleartext

    fun setBaseURL(value: String) = scope.launch {
        // `error` is deliberately left alone: the endpoint change triggers a
        // model fetch whose result owns it, and clearing it here would race
        // that fetch and could swallow its warning.
        val dropped = repo.setBaseURL(value.trim()) ?: return@launch
        state.update {
            it.copy(
                credentialNotice = text(R.string.notice_key_cleared_moved, dropped),
            )
        }
    }

    // A key that cannot be encrypted is not stored at all. Keeping the
    // plaintext instead would leave the user believing it is protected.
    fun setApiKey(value: String) =
        scope.launch { guardCredentials { repo.setApiKey(value) } }

    /** The settings collector refetches (or blocks) the models once the write lands. */
    fun setAllowCleartext(enabled: Boolean) =
        scope.launch { repo.setAllowCleartext(enabled) }

    fun setRetry(policy: Retry.Policy) = scope.launch { repo.setRetry(policy) }

    fun setModel(value: String) = scope.launch { repo.setModel(value) }
    fun setThinking(value: Thinking) = scope.launch { repo.setThinking(value) }
    fun setThinkingLevels(levels: List<String>) = scope.launch { repo.setThinkingLevels(levels) }
    fun setReplayReasoning(enabled: Boolean) = scope.launch { repo.setReplayReasoning(enabled) }
    fun setSampling(value: Sampling) = scope.launch { repo.setSampling(value) }
    fun setToolPolicies(policies: Map<String, ToolPolicy>) =
        scope.launch { repo.setToolPolicies(policies) }

    fun setToolCallLimit(limit: Int) = scope.launch { repo.setToolCallLimit(limit) }

    fun setSearchEngines(engines: List<SearchEngine>, active: String) =
        scope.launch { repo.setSearchEngines(engines, active) }

    fun setMcpServers(servers: List<McpServer>) =
        scope.launch { guardCredentials { repo.setMcpServers(servers) } }

    /**
     * For the server dialog, which shows what failed; throws rather than reporting through [state].
     * A plain HTTP server is refused here just as [com.hatsyrei.maidnative.ui.chat.ChatViewModel.refreshModels] refuses the chat endpoint.
     */
    suspend fun listMcpTools(url: String, token: String): List<McpToolInfo> {
        if (cleartextBlocked(url)) throw McpException(text(R.string.mcp_url_cleartext_blocked))
        return mcp.listTools(url, token)
    }

    fun setExportMedia(enabled: Boolean) = scope.launch { repo.setExportMedia(enabled) }
    fun setAutoTitle(enabled: Boolean) = scope.launch { repo.setAutoTitle(enabled) }

    fun setAutoScroll(enabled: Boolean) = scope.launch { repo.setAutoScroll(enabled) }
    fun setAccentColor(argb: Int) = scope.launch { repo.setAccentColor(argb) }
    fun setTintSurfaces(enabled: Boolean) = scope.launch { repo.setTintSurfaces(enabled) }
    fun setAvatarSize(dp: Int) = scope.launch { repo.setAvatarSize(dp) }
    fun setUserName(value: String) = scope.launch { repo.setUserName(value) }
    fun setAssistantName(value: String) = scope.launch { repo.setAssistantName(value) }
    fun setNameplate(value: String) = scope.launch { repo.setNameplate(value) }
    fun setDefaultSystemPrompt(value: String) = scope.launch { repo.setSystemPrompt(value) }
    fun savePromptPreset(id: String?, name: String, text: String) =
        scope.launch { repo.savePromptPreset(id, name, text) }
    fun deletePromptPreset(id: String) = scope.launch { repo.deletePromptPreset(id) }

    fun savePreset(name: String, baseURL: String, apiKey: String) =
        scope.launch { guardCredentials { repo.savePreset(name, baseURL, apiKey) } }

    fun applyPreset(preset: SettingsRepository.EndpointPreset) = scope.launch {
        if (!preset.keyReadable) {
            state.update {
                it.copy(
                    credentialNotice = text(R.string.notice_preset_key_unreadable, preset.name),
                )
            }
            return@launch
        }
        guardCredentials { repo.applyPreset(preset) }
    }

    fun renamePreset(id: String, name: String) =
        scope.launch { guardCredentials { repo.renamePreset(id, name) } }

    fun deletePreset(id: String) =
        scope.launch { guardCredentials { repo.deletePreset(id) } }

    fun editEndpointModels(presetId: String, transform: (EndpointModels) -> EndpointModels) =
        scope.launch { guardCredentials { repo.editEndpointModels(presetId, transform) } }

    /**
     * The ids saved endpoint [preset] serves, for adding model rows. The one the
     * app is pointed at reuses the list already loaded; any other is asked on
     * the spot, with the key saved for it, at the URL saved with it.
     */
    suspend fun listModels(preset: SettingsRepository.EndpointPreset): Result<Map<String, Modalities>> {
        val s = state.value.settings
        if (preset.matches(s.baseURL, s.apiKey) && state.value.models.isNotEmpty()) {
            return Result.success(state.value.run { models.associateWith { modalities[it] ?: Modalities.UNKNOWN } })
        }
        if (!preset.keyReadable) {
            return Result.failure(IllegalStateException(text(R.string.notice_preset_key_unreadable, preset.name)))
        }
        if (cleartextBlocked(preset.baseURL)) {
            return Result.failure(IllegalStateException(text(R.string.error_cleartext_blocked)))
        }
        return try {
            Result.success(
                withContext(Dispatchers.IO) {
                    client.listModels(OpenAiClient.Config(preset.baseURL, preset.apiKey, ""))
                        .associate { it.id to it.modalities }
                },
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(IllegalStateException(e.userMessage(app), e))
        }
    }

    /**
     * Runs a credential write, which fails as a unit if the Keystore is
     * unavailable. Nothing is persisted in that case.
     */
    private suspend fun guardCredentials(block: suspend () -> Unit) {
        runCatching { block() }
            .onSuccess { state.update { it.copy(credentialNotice = null) } }
            .onFailure { failure -> state.update { it.copy(credentialNotice = failure.notice()) } }
    }

    private fun Throwable.notice(): String = when (this) {
        is SecretUnavailableException -> message ?: text(R.string.notice_key_insecure)
        else -> text(R.string.notice_key_save_failed, message ?: this::class.java.simpleName)
    }

    /** Copies the picked image into app storage, then selects it. */
    fun importNameplate(uri: Uri) = scope.launch {
        val imported = withContext(Dispatchers.IO) {
            runCatching { nameplateStore.import(uri) }.getOrDefault(false)
        }
        if (imported) {
            repo.setCustomNameplate(System.currentTimeMillis())
        } else {
            state.update { it.copy(error = text(R.string.error_image_load)) }
        }
    }

    /** Copies the picked image into app storage as [role]'s profile picture. */
    fun importAvatar(role: AvatarStore.Role, uri: Uri) = scope.launch {
        val imported = withContext(Dispatchers.IO) {
            runCatching { avatarStore.import(role, uri) }.getOrDefault(false)
        }
        if (imported) {
            repo.setAvatar(role, System.currentTimeMillis())
        } else {
            state.update { it.copy(error = text(R.string.error_image_load)) }
        }
    }

    fun removeAvatar(role: AvatarStore.Role) = scope.launch {
        withContext(Dispatchers.IO) { avatarStore.delete(role) }
        repo.setAvatar(role, 0L)
    }

    /** Clear transient scan state so re-entering Settings shows a fresh scan button. */
    fun resetScan() {
        state.update { it.copy(scanning = false, foundURL = null) }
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
        if (state.value.scanning) return
        state.update { it.copy(scanning = true, foundURL = null, error = null) }
        scope.launch {
            repo.setScanOptions(port, prefixLength)
            val found = withContext(Dispatchers.IO) {
                runCatching { EndpointScanner.scanForEndpoint(port, prefixLength) }
            }
            found.onSuccess { url ->
                if (url != null) {
                    state.update { it.copy(foundURL = url) }
                    // Triggers refreshModels via the settings collector. Any key
                    // bound to the previous endpoint is dropped by the write, so
                    // that fetch cannot carry it to whichever host won the race.
                    val dropped = repo.setBaseURL(url)
                    if (dropped != null) {
                        state.update {
                            it.copy(
                                credentialNotice = text(R.string.notice_key_cleared_scan, dropped),
                            )
                        }
                    }
                } else {
                    state.update {
                        it.copy(
                            error = text(R.string.error_scan_none, port, prefixLength),
                        )
                    }
                }
            }.onFailure { failure ->
                state.update { it.copy(error = failure.userMessage(app)) }
            }
            state.update { it.copy(scanning = false) }
        }
    }

    /** "Don't ask again" for built-in tool [name]. */
    suspend fun stopAsking(name: String) = repo.stopAsking(name)

    /** "Don't ask again" for MCP [tool] of server [serverId]. */
    suspend fun trustTool(serverId: String, tool: String) = guardCredentials {
        repo.setMcpServers(
            mcpServers.value.map {
                if (it.id == serverId) it.copy(trustedTools = it.trustedTools + tool) else it
            },
        )
    }
}

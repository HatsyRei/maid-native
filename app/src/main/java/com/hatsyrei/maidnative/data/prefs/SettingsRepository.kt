package com.hatsyrei.maidnative.data.prefs

import android.content.Context
import androidx.datastore.core.DataMigration
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.hatsyrei.maidnative.data.remote.EndpointScanner
import com.hatsyrei.maidnative.data.remote.Endpoints
import com.hatsyrei.maidnative.data.remote.Retry
import com.hatsyrei.maidnative.data.store.AvatarStore
import com.hatsyrei.maidnative.domain.ConversationDefaults
import com.hatsyrei.maidnative.domain.EndpointModels
import com.hatsyrei.maidnative.domain.PromptPreset
import com.hatsyrei.maidnative.domain.PromptPresets
import com.hatsyrei.maidnative.domain.Sampling
import com.hatsyrei.maidnative.domain.Thinking
import com.hatsyrei.maidnative.domain.tools.Mcp
import com.hatsyrei.maidnative.domain.tools.McpServer
import com.hatsyrei.maidnative.domain.tools.SearchEngine
import com.hatsyrei.maidnative.domain.tools.ToolPolicy
import com.hatsyrei.maidnative.domain.tools.WebSearch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(
    name = "settings",
    produceMigrations = { listOf(SettingsRepository.PinBaseUrl) },
)

/** Endpoint/model settings persisted via Jetpack DataStore (replaces the RN app's AsyncStorage + use-stored-* hooks). */
class SettingsRepository(private val context: Context) {

    data class Settings(
        val baseURL: String = DEFAULT_BASE_URL,
        val apiKey: String = "",
        /**
         * True when a key is stored but this device's Keystore can no longer
         * decrypt it. [apiKey] reads empty in that case, and the difference
         * matters: "no key" and "unreadable key" call for different fixes.
         */
        val apiKeyUnreadable: Boolean = false,
        /**
         * Whether plain-HTTP endpoints may be contacted at all. Off by default,
         * because an API key sent over HTTP is readable by anything on the same
         * network; local servers need it turned on deliberately.
         */
        val allowCleartext: Boolean = false,
        /**
         * How chat requests the endpoint failed before accepting are sent again.
         * Off by default so a misconfigured endpoint says so at once.
         */
        val retry: Retry.Policy = Retry.Policy(),
        val model: String = "",
        val systemPrompt: String = DEFAULT_SYSTEM_PROMPT,
        /**
         * Whether the model may think, and how hard. On/off is sent as
         * `chat_template_kwargs.enable_thinking` so a server whose default is
         * "off" (a `--reasoning off` flag, or a models.ini entry) still honours
         * the choice; endpoints that reject the argument fall back silently.
         * A level is sent as `reasoning_effort`. Global, not per model.
         */
        val thinking: Thinking = Thinking(),
        /** What the Thinking menu offers besides Off and On; each is sent as typed. */
        val thinkingLevels: List<String> = Thinking.DEFAULT_LEVELS,
        /**
         * Whether earlier replies' thinking goes back to the model as
         * `reasoning_content`. Off by default: most models are not trained to
         * read it back, and it costs context.
         */
        val replayReasoning: Boolean = false,
        /**
         * Sampling fields the user has taken over. Empty by default, and an
         * absent field is left out of the request entirely so the endpoint (and
         * the model's own recommended settings) still decide it.
         */
        val sampling: Sampling = Sampling(),
        /**
         * Names of the tools the model may call. Empty by default: an endpoint
         * without tool support may reject a request that lists any.
         */
        val enabledTools: Set<String> = emptySet(),
        /** Of [enabledTools], those whose calls wait for the user's approval. */
        val askTools: Set<String> = emptySet(),
        /**
         * How many tool calls one reply may make, or 0 for no limit (the
         * default). The model is told; calls past it are refused, not run.
         */
        val toolCallLimit: Int = 0,
        /** Id of the search engine `web_search` uses; see [WebSearch.active] for when it names none. */
        val searchEngine: String = "",
        /**
         * Whether exports inline image and audio bytes. Off keeps the JSON
         * small, at the cost of those attachments not surviving the round trip.
         */
        val exportMedia: Boolean = true,
        /** Whether a chat still called "New Chat" asks the model for a title after a reply. */
        val autoTitle: Boolean = false,
        /** Whether sending a message scrolls it up near the top, for the reply to grow in below. */
        val autoScroll: Boolean = false,
        /** ARGB accent, or 0 for the built-in blue. */
        val accentColor: Int = 0,
        /** Whether the neutral surfaces (cards, menus, dialogs, composer) take the accent's hue. */
        val tintSurfaces: Boolean = false,
        /** Profile picture size on message cards in dp, or [AVATAR_HIDDEN] to show none. */
        val avatarSize: Int = DEFAULT_AVATAR_SIZE,
        /** Role labels shown on message cards. */
        val userName: String = DEFAULT_USER_NAME,
        val assistantName: String = DEFAULT_ASSISTANT_NAME,
        /**
         * Import time of each role's profile picture, or 0 when none is set.
         * The image itself lives at a fixed path, so the stamp is both the
         * "is one set" flag and what busts its decoded cache.
         */
        val userAvatar: Long = 0L,
        val assistantAvatar: Long = 0L,
        val nameplate: String = DEFAULT_NAMEPLATE,
        /** Import time of the custom nameplate; only used to invalidate its decoded cache. */
        val nameplateStamp: Long = 0L,
        /** Port probed by the endpoint scan. */
        val scanPort: Int = EndpointScanner.DEFAULT_PORT,
        /** Subnet size swept by the endpoint scan, as a CIDR prefix length. */
        val scanPrefixLength: Int = EndpointScanner.DEFAULT_PREFIX_LENGTH,
    )

    /**
     * A saved Base URL + API key pair. API keys aren't memorable the way
     * passwords are, so the app holds them for the endpoints the user switches
     * between; [apiKey] is encrypted at rest by [SecretCipher].
     */
    data class EndpointPreset(
        val id: String,
        val name: String,
        val baseURL: String,
        val apiKey: String,
        /**
         * The ciphertext as stored, or empty once [apiKey] has been replaced.
         * Every preset write re-encodes the whole list, so reusing it keeps an
         * edit from re-encrypting keys it never touched, and keeps an entry this
         * device can no longer decrypt from being destroyed by re-encrypting the
         * empty [apiKey] substituted for it.
         */
        val storedKey: String = "",
        val keyReadable: Boolean = true,
        /** What the user set for the models this endpoint serves. */
        val models: EndpointModels = EndpointModels(),
    ) {
        /** Whether this is the endpoint the app is pointed at; there is no stored "active" id. */
        fun matches(baseURL: String, apiKey: String): Boolean =
            this.baseURL == baseURL && keyReadable && this.apiKey == apiKey
    }

    val settings: Flow<Settings> = context.dataStore.data.map { prefs ->
        val baseURL = prefs[KEY_BASE_URL] ?: DEFAULT_BASE_URL
        val apiKey = decodeApiKey(prefs[KEY_API_KEY] ?: "")
        val thinkingLevels = Thinking.decodeLevels(prefs[KEY_THINKING_LEVELS])
        Settings(
            baseURL = baseURL,
            apiKey = apiKey ?: "",
            apiKeyUnreadable = apiKey == null,
            allowCleartext = prefs[KEY_ALLOW_CLEARTEXT] ?: false,
            retry = Retry.Policy(
                retries = prefs[KEY_RETRIES] ?: 0,
                firstWaitMs = prefs[KEY_RETRY_FIRST_WAIT],
                maxWaitMs = prefs[KEY_RETRY_MAX_WAIT],
                fixed = prefs[KEY_RETRY_FIXED] ?: false,
            ).normalized(),
            model = prefs[KEY_MODEL] ?: "",
            systemPrompt = prefs[KEY_SYSTEM_PROMPT]?.takeIf { it.isNotBlank() } ?: DEFAULT_SYSTEM_PROMPT,
            thinking = Thinking.resolve(prefs[KEY_REASONING] ?: true, prefs[KEY_THINKING_EFFORT], thinkingLevels),
            thinkingLevels = thinkingLevels,
            replayReasoning = prefs[KEY_REPLAY_REASONING] ?: false,
            sampling = Sampling.decode(prefs[KEY_SAMPLING]),
            enabledTools = prefs[KEY_ENABLED_TOOLS] ?: emptySet(),
            askTools = prefs[KEY_ASK_TOOLS] ?: emptySet(),
            toolCallLimit = (prefs[KEY_TOOL_CALL_LIMIT] ?: 0).coerceAtLeast(0),
            searchEngine = prefs[KEY_SEARCH_ENGINE] ?: "",
            exportMedia = prefs[KEY_EXPORT_MEDIA] ?: true,
            autoTitle = prefs[KEY_AUTO_TITLE] ?: false,
            autoScroll = prefs[KEY_AUTO_SCROLL] ?: false,
            accentColor = prefs[KEY_ACCENT] ?: 0,
            tintSurfaces = prefs[KEY_TINT_SURFACES] ?: false,
            avatarSize = normalizeAvatarSize(prefs[KEY_AVATAR_SIZE] ?: DEFAULT_AVATAR_SIZE),
            // A cleared field falls back to the default rather than a blank label.
            userName = prefs[KEY_USER_NAME]?.takeIf { it.isNotBlank() } ?: DEFAULT_USER_NAME,
            assistantName = prefs[KEY_ASSISTANT_NAME]?.takeIf { it.isNotBlank() }
                ?: DEFAULT_ASSISTANT_NAME,
            userAvatar = prefs[KEY_USER_AVATAR] ?: 0L,
            assistantAvatar = prefs[KEY_ASSISTANT_AVATAR] ?: 0L,
            nameplate = prefs[KEY_NAMEPLATE] ?: DEFAULT_NAMEPLATE,
            nameplateStamp = prefs[KEY_NAMEPLATE_STAMP] ?: 0L,
            scanPort = (prefs[KEY_SCAN_PORT] ?: EndpointScanner.DEFAULT_PORT).coerceIn(MIN_PORT, MAX_PORT),
            scanPrefixLength = (prefs[KEY_SCAN_PREFIX] ?: EndpointScanner.DEFAULT_PREFIX_LENGTH)
                .takeIf { it in EndpointScanner.PREFIX_CHOICES } ?: EndpointScanner.DEFAULT_PREFIX_LENGTH,
        )
    }.flowOn(Dispatchers.IO).distinctUntilChanged()

    val presets: Flow<List<EndpointPreset>> = context.dataStore.data
        // DataStore re-emits the whole snapshot on every write, including ones
        // this flow has nothing to do with (the active chat changes on each
        // conversation switch). Narrowing to the stored value first means the
        // JSON parse and its per-entry Keystore decrypt run only on a real edit.
        .map { it[KEY_PRESETS] }
        .distinctUntilChanged()
        .map { decodePresets(it) }
        .flowOn(Dispatchers.IO)

    /** Narrowed to the stored value first so unrelated writes don't re-parse the list. */
    val promptPresets: Flow<List<PromptPreset>> = context.dataStore.data
        .map { it[KEY_PROMPT_PRESETS] }
        .distinctUntilChanged()
        .map { PromptPresets.decode(it) }
        .flowOn(Dispatchers.IO)

    /** Narrowed to the stored value first, as [presets] is, so tokens are decrypted only on a real edit. */
    val mcpServers: Flow<List<McpServer>> = context.dataStore.data
        .map { it[KEY_MCP_SERVERS] }
        .distinctUntilChanged()
        .map { decodeMcpServers(it) }
        .flowOn(Dispatchers.IO)

    /** Narrowed to the stored value first so unrelated writes don't re-parse the list. */
    val searchEngines: Flow<List<SearchEngine>> = context.dataStore.data
        .map { it[KEY_SEARCH_ENGINES] }
        .distinctUntilChanged()
        .map { WebSearch.decode(it) }
        .flowOn(Dispatchers.IO)

    /**
     * Root id of the conversation the app was last in, so a relaunch reopens it.
     * Kept out of [Settings] because it changes on every chat switch and nothing
     * in the UI reads it after startup.
     */
    val activeChat: Flow<String?> = context.dataStore.data.map { it[KEY_ACTIVE_CHAT] }

    // Decrypting through the Android Keystore is an IPC round trip, and the
    // ciphertext only changes when the user edits the key, so the last result is
    // held rather than re-derived for every snapshot the settings flow maps.
    @Volatile
    private var decodedApiKey: Pair<String, String?>? = null

    private fun decodeApiKey(stored: String): String? {
        decodedApiKey?.let { (cipher, plain) -> if (cipher == stored) return plain }
        return SecretCipher.decode(stored).also { decodedApiKey = stored to it }
    }

    /**
     * Points the app at [value], and drops the stored API key when that moves to
     * a different origin than the key was entered for. Returns the origin whose
     * key was dropped, or null if nothing was dropped.
     *
     * Without this, editing the Base URL — or accepting whatever host won the
     * local-network scan race — makes the very next `/models` fetch hand the
     * user's key to a server they never gave it to.
     */
    suspend fun setBaseURL(value: String): String? {
        var dropped: String? = null
        context.dataStore.edit { prefs ->
            val previous = prefs[KEY_BASE_URL] ?: DEFAULT_BASE_URL
            prefs[KEY_BASE_URL] = value
            if (prefs[KEY_API_KEY].isNullOrEmpty()) return@edit
            val stored = prefs[KEY_API_KEY_ORIGIN]
            // A key entered while no endpoint was configured has never been sent
            // anywhere, so the endpoint the user is naming now adopts it rather
            // than the user being made to paste it again.
            if (stored == null && previous.isBlank()) {
                prefs[KEY_API_KEY_ORIGIN] = Endpoints.origin(value) ?: ""
                return@edit
            }
            // A key written before origins were recorded is adopted by whatever
            // endpoint was configured at the moment it is first moved away from.
            val bound = stored ?: Endpoints.origin(previous)
            if (bound != null && bound == Endpoints.origin(value)) return@edit
            prefs.remove(KEY_API_KEY)
            prefs.remove(KEY_API_KEY_ORIGIN)
            dropped = bound ?: previous
        }
        return dropped
    }

    /**
     * @throws SecretUnavailableException if the key cannot be encrypted, leaving
     * the stored key untouched. Encryption runs before the edit opens so a
     * failure cannot half-write the pair.
     */
    suspend fun setApiKey(value: String): Unit = withContext(Dispatchers.IO) {
        val cipher = SecretCipher.encode(value)
        context.dataStore.edit { prefs ->
            prefs.putKey(cipher, prefs[KEY_BASE_URL] ?: DEFAULT_BASE_URL)
        }
    }

    suspend fun setModel(value: String) = edit(KEY_MODEL, value)
    suspend fun setUserName(value: String) = edit(KEY_USER_NAME, value.trim())
    suspend fun setAssistantName(value: String) = edit(KEY_ASSISTANT_NAME, value.trim())
    suspend fun setNameplate(value: String) = edit(KEY_NAMEPLATE, value)

    /** The prompt new chats are seeded with; blank restores [DEFAULT_SYSTEM_PROMPT]. */
    suspend fun setSystemPrompt(value: String) {
        val trimmed = value.trim()
        context.dataStore.edit {
            if (trimmed.isEmpty()) it.remove(KEY_SYSTEM_PROMPT) else it[KEY_SYSTEM_PROMPT] = trimmed
        }
    }

    /** See [PromptPresets.upsert]; a null [id] saves a new preset. */
    suspend fun savePromptPreset(id: String?, name: String, text: String) = editPromptPresets {
        PromptPresets.upsert(it, id, name, text)
    }

    suspend fun deletePromptPreset(id: String) = editPromptPresets { presets -> presets.filterNot { it.id == id } }

    private suspend fun editPromptPresets(transform: (List<PromptPreset>) -> List<PromptPreset>) {
        context.dataStore.edit { prefs ->
            val next = transform(PromptPresets.decode(prefs[KEY_PROMPT_PRESETS]))
            if (next.isEmpty()) prefs.remove(KEY_PROMPT_PRESETS) else prefs[KEY_PROMPT_PRESETS] = PromptPresets.encode(next)
        }
    }

    suspend fun setThinking(value: Thinking) {
        context.dataStore.edit {
            it[KEY_REASONING] = value.enabled
            val effort = value.effort?.takeIf { value.enabled }
            if (effort == null) it.remove(KEY_THINKING_EFFORT) else it[KEY_THINKING_EFFORT] = effort
        }
    }

    /** The defaults are not stored, so a better default reaches them; a removed level stops being sent. */
    suspend fun setThinkingLevels(levels: List<String>) {
        val clean = Thinking.clean(levels)
        context.dataStore.edit {
            if (clean == Thinking.DEFAULT_LEVELS) {
                it.remove(KEY_THINKING_LEVELS)
            } else {
                it[KEY_THINKING_LEVELS] = Thinking.encodeLevels(clean)
            }
            if (it[KEY_THINKING_EFFORT] !in clean) it.remove(KEY_THINKING_EFFORT)
        }
    }

    suspend fun setSampling(value: Sampling) {
        val encoded = value.encode()
        context.dataStore.edit {
            if (encoded.isEmpty()) it.remove(KEY_SAMPLING) else it[KEY_SAMPLING] = encoded
        }
    }

    /** Off tools are left out of both sets; written together so a request never sees half of a change. */
    suspend fun setToolPolicies(policies: Map<String, ToolPolicy>) {
        val enabled = policies.filterValues { it != ToolPolicy.OFF }.keys
        val ask = policies.filterValues { it == ToolPolicy.ASK }.keys
        context.dataStore.edit {
            if (enabled.isEmpty()) it.remove(KEY_ENABLED_TOOLS) else it[KEY_ENABLED_TOOLS] = enabled
            if (ask.isEmpty()) it.remove(KEY_ASK_TOOLS) else it[KEY_ASK_TOOLS] = ask
        }
    }

    /** 0 (no limit) is removed rather than stored. */
    suspend fun setToolCallLimit(limit: Int) {
        context.dataStore.edit {
            if (limit <= 0) it.remove(KEY_TOOL_CALL_LIMIT) else it[KEY_TOOL_CALL_LIMIT] = limit
        }
    }

    /** The list and the active engine together, so deleting the active one never leaves a stale id half-written. */
    suspend fun setSearchEngines(engines: List<SearchEngine>, active: String) {
        context.dataStore.edit {
            if (engines.isEmpty()) it.remove(KEY_SEARCH_ENGINES) else it[KEY_SEARCH_ENGINES] = WebSearch.encode(engines)
            if (active.isEmpty()) it.remove(KEY_SEARCH_ENGINE) else it[KEY_SEARCH_ENGINE] = active
        }
    }

    /** "Don't ask again" from a call waiting for approval. */
    suspend fun stopAsking(name: String) {
        context.dataStore.edit { prefs ->
            val ask = (prefs[KEY_ASK_TOOLS] ?: emptySet()) - name
            if (ask.isEmpty()) prefs.remove(KEY_ASK_TOOLS) else prefs[KEY_ASK_TOOLS] = ask
        }
    }

    suspend fun setExportMedia(enabled: Boolean) {
        context.dataStore.edit { it[KEY_EXPORT_MEDIA] = enabled }
    }

    suspend fun setAutoTitle(enabled: Boolean) {
        context.dataStore.edit { it[KEY_AUTO_TITLE] = enabled }
    }

    suspend fun setReplayReasoning(enabled: Boolean) {
        context.dataStore.edit { it[KEY_REPLAY_REASONING] = enabled }
    }

    suspend fun setAutoScroll(enabled: Boolean) {
        context.dataStore.edit { it[KEY_AUTO_SCROLL] = enabled }
    }

    suspend fun setAllowCleartext(enabled: Boolean) {
        context.dataStore.edit { it[KEY_ALLOW_CLEARTEXT] = enabled }
    }

    /** A wait left at its default is removed rather than stored, so a better default reaches it. */
    suspend fun setRetry(policy: Retry.Policy) {
        val p = policy.normalized()
        context.dataStore.edit {
            it[KEY_RETRIES] = p.retries
            if (p.firstWaitMs == null) it.remove(KEY_RETRY_FIRST_WAIT) else it[KEY_RETRY_FIRST_WAIT] = p.firstWaitMs
            if (p.maxWaitMs == null) it.remove(KEY_RETRY_MAX_WAIT) else it[KEY_RETRY_MAX_WAIT] = p.maxWaitMs
            it[KEY_RETRY_FIXED] = p.fixed
        }
    }

    suspend fun setAccentColor(argb: Int) {
        context.dataStore.edit { it[KEY_ACCENT] = argb }
    }

    suspend fun setTintSurfaces(enabled: Boolean) {
        context.dataStore.edit { it[KEY_TINT_SURFACES] = enabled }
    }

    suspend fun setAvatarSize(dp: Int) {
        context.dataStore.edit { it[KEY_AVATAR_SIZE] = normalizeAvatarSize(dp) }
    }

    suspend fun setActiveChat(rootId: String?) {
        context.dataStore.edit {
            if (rootId == null) it.remove(KEY_ACTIVE_CHAT) else it[KEY_ACTIVE_CHAT] = rootId
        }
    }

    /** Written together so a scan reads one consistent pair. */
    suspend fun setScanOptions(port: Int, prefixLength: Int) {
        context.dataStore.edit {
            it[KEY_SCAN_PORT] = port.coerceIn(MIN_PORT, MAX_PORT)
            it[KEY_SCAN_PREFIX] = prefixLength
        }
    }

    /** Selects the freshly imported custom image; the stamp busts its decoded cache. */
    suspend fun setCustomNameplate(stamp: Long) {
        context.dataStore.edit {
            it[KEY_NAMEPLATE] = NAMEPLATE_CUSTOM
            it[KEY_NAMEPLATE_STAMP] = stamp
        }
    }

    /** Records a freshly imported profile picture, or clears it when [stamp] is 0. */
    suspend fun setAvatar(role: AvatarStore.Role, stamp: Long) {
        val key = when (role) {
            AvatarStore.Role.USER -> KEY_USER_AVATAR
            AvatarStore.Role.ASSISTANT -> KEY_ASSISTANT_AVATAR
        }
        context.dataStore.edit { if (stamp == 0L) it.remove(key) else it[key] = stamp }
    }

    private suspend fun edit(key: Preferences.Key<String>, value: String) {
        context.dataStore.edit { it[key] = value }
    }

    /** Adds a preset, or overwrites whichever one already carries [name]. */
    suspend fun savePreset(name: String, baseURL: String, apiKey: String) = editPresets { presets ->
        val trimmed = name.trim()
        val existing = presets.firstOrNull { it.name.equals(trimmed, ignoreCase = true) }
        if (existing == null) {
            presets + EndpointPreset(UUID.randomUUID().toString(), trimmed, baseURL, apiKey)
        } else {
            presets.map {
                if (it.id == existing.id) {
                    it.copy(
                        name = trimmed,
                        baseURL = baseURL,
                        apiKey = apiKey,
                        storedKey = "",
                        keyReadable = true,
                    )
                } else {
                    it
                }
            }
        }
    }

    /** Takes over [name] the way [savePreset] does, dropping whichever preset held it before. */
    suspend fun renamePreset(id: String, name: String) = editPresets { presets ->
        val trimmed = name.trim()
        presets
            .filterNot { it.id != id && it.name.equals(trimmed, ignoreCase = true) }
            .map { if (it.id == id) it.copy(name = trimmed) else it }
    }

    suspend fun deletePreset(id: String) = editPresets { presets -> presets.filterNot { it.id == id } }

    /** Applied to what is stored, so two quick edits in a row cannot undo each other. */
    suspend fun editEndpointModels(id: String, transform: (EndpointModels) -> EndpointModels) = editPresets { presets ->
        presets.map { if (it.id == id) it.copy(models = transform(it.models)) else it }
    }

    /**
     * Switches the live endpoint in a single write, so the settings collector
     * sees one emission and fires one model fetch rather than two. Base URL and
     * key move together, so this is the one path that legitimately re-binds the
     * key to a new origin.
     *
     * @throws SecretUnavailableException if the key cannot be encrypted, in
     * which case neither half is applied.
     */
    suspend fun applyPreset(preset: EndpointPreset): Unit = withContext(Dispatchers.IO) {
        val cipher = preset.storedKey.ifEmpty { SecretCipher.encode(preset.apiKey) }
        context.dataStore.edit {
            it[KEY_BASE_URL] = preset.baseURL
            it.putKey(cipher, preset.baseURL)
        }
    }

    /** Stores [cipher] bound to the origin of [url], or clears both when it is empty. */
    private fun MutablePreferences.putKey(cipher: String, url: String) {
        if (cipher.isEmpty()) {
            remove(KEY_API_KEY)
            remove(KEY_API_KEY_ORIGIN)
            return
        }
        this[KEY_API_KEY] = cipher
        // With no endpoint to bind to, the key is left unbound for the first one
        // the user configures; until then it has nowhere to be sent.
        if (url.isBlank()) {
            remove(KEY_API_KEY_ORIGIN)
            return
        }
        // An unparseable URL gets an origin nothing can match, so the key is
        // dropped rather than sent, the moment the endpoint is corrected.
        this[KEY_API_KEY_ORIGIN] = Endpoints.origin(url) ?: ""
    }

    private suspend fun editPresets(transform: (List<EndpointPreset>) -> List<EndpointPreset>) {
        // DataStore runs the transform, and so the Keystore calls, in the caller's context.
        withContext(Dispatchers.IO) {
            context.dataStore.edit { prefs ->
                val current = decodePresets(prefs[KEY_PRESETS], decrypt = false)
                prefs[KEY_PRESETS] = encodePresets(transform(current))
            }
        }
    }

    /** Without [decrypt], entries carry only their ciphertext, which is all a rewrite needs. */
    private fun decodePresets(raw: String?, decrypt: Boolean = true): List<EndpointPreset> {
        if (raw.isNullOrEmpty()) return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { i ->
                val entry = array.optJSONObject(i) ?: return@mapNotNull null
                val id = entry.optString(FIELD_ID).ifEmpty { return@mapNotNull null }
                val storedKey = entry.optString(FIELD_API_KEY)
                val apiKey = if (decrypt) SecretCipher.decode(storedKey) else ""
                EndpointPreset(
                    id = id,
                    name = entry.optString(FIELD_NAME),
                    baseURL = entry.optString(FIELD_BASE_URL),
                    apiKey = apiKey ?: "",
                    storedKey = storedKey,
                    keyReadable = apiKey != null,
                    models = EndpointModels.decode(entry.optJSONObject(FIELD_MODELS)),
                )
            }
        }.getOrDefault(emptyList())
    }

    /**
     * @throws SecretUnavailableException if a new token cannot be encrypted, in
     * which case nothing is written.
     */
    suspend fun setMcpServers(servers: List<McpServer>): Unit = withContext(Dispatchers.IO) {
        val encoded = encodeMcpServers(servers)
        context.dataStore.edit {
            if (servers.isEmpty()) it.remove(KEY_MCP_SERVERS) else it[KEY_MCP_SERVERS] = encoded
        }
    }

    private fun decodeMcpServers(raw: String?): List<McpServer> {
        if (raw.isNullOrEmpty()) return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { i ->
                val entry = array.optJSONObject(i) ?: return@mapNotNull null
                val id = entry.optString(FIELD_ID).ifEmpty { return@mapNotNull null }
                val storedToken = entry.optString(FIELD_TOKEN)
                val token = SecretCipher.decode(storedToken)
                val disabled = entry.optJSONArray(FIELD_DISABLED_TOOLS) ?: JSONArray()
                val trustedTools = entry.optJSONArray(FIELD_TRUSTED_TOOLS) ?: JSONArray()
                McpServer(
                    id = id,
                    name = entry.optString(FIELD_NAME),
                    url = entry.optString(FIELD_URL),
                    token = token.orEmpty(),
                    storedToken = storedToken,
                    tokenReadable = token != null,
                    enabled = entry.optBoolean(FIELD_ENABLED, true),
                    tools = Mcp.decodeTools(entry.optJSONArray(FIELD_TOOLS)),
                    disabledTools = (0 until disabled.length()).mapTo(HashSet()) { disabled.optString(it) },
                    trusted = entry.optBoolean(FIELD_TRUSTED),
                    trustedTools = (0 until trustedTools.length()).mapTo(HashSet()) { trustedTools.optString(it) },
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun encodeMcpServers(servers: List<McpServer>): String = JSONArray().apply {
        for (server in servers) {
            put(
                JSONObject()
                    .put(FIELD_ID, server.id)
                    .put(FIELD_NAME, server.name)
                    .put(FIELD_URL, server.url)
                    .put(FIELD_TOKEN, server.storedToken.ifEmpty { SecretCipher.encode(server.token) })
                    .put(FIELD_ENABLED, server.enabled)
                    .put(FIELD_TOOLS, Mcp.encodeTools(server.tools))
                    .put(FIELD_DISABLED_TOOLS, JSONArray(server.disabledTools.sorted()))
                    .put(FIELD_TRUSTED, server.trusted)
                    .put(FIELD_TRUSTED_TOOLS, JSONArray(server.trustedTools.sorted())),
            )
        }
    }.toString()

    private fun encodePresets(presets: List<EndpointPreset>): String {
        val array = JSONArray()
        presets.forEach {
            array.put(
                JSONObject()
                    .put(FIELD_ID, it.id)
                    .put(FIELD_NAME, it.name)
                    .put(FIELD_BASE_URL, it.baseURL)
                    .put(FIELD_API_KEY, it.storedKey.ifEmpty { SecretCipher.encode(it.apiKey) })
                    .putOpt(FIELD_MODELS, it.models.encode()),
            )
        }
        return array.toString()
    }

    companion object {
        /** No endpoint until the user names one; the field only suggests a local server. */
        const val DEFAULT_BASE_URL = ""

        /** The default before there was none; installs that never changed it still rely on it. */
        private const val LEGACY_DEFAULT_BASE_URL = "https://api.openai.com/v1"

        /**
         * Writes the Base URL down once, so changing [DEFAULT_BASE_URL] cannot
         * silently repoint an install (and the API key bound to its origin).
         * A store holding any setting predates the empty default and was relying
         * on [LEGACY_DEFAULT_BASE_URL]; an empty store is a fresh install.
         */
        internal val PinBaseUrl = object : DataMigration<Preferences> {
            override suspend fun shouldMigrate(currentData: Preferences) = currentData[KEY_BASE_URL] == null

            override suspend fun migrate(currentData: Preferences): Preferences =
                currentData.toMutablePreferences().apply {
                    this[KEY_BASE_URL] =
                        if (currentData.asMap().isEmpty()) DEFAULT_BASE_URL else LEGACY_DEFAULT_BASE_URL
                }

            override suspend fun cleanUp() = Unit
        }
        const val DEFAULT_SYSTEM_PROMPT = ConversationDefaults.SYSTEM_PROMPT

        const val DEFAULT_USER_NAME = "User"
        const val DEFAULT_ASSISTANT_NAME = "Assistant"

        const val NAMEPLATE_NONE = "none"
        const val NAMEPLATE_BLOSSOM = "blossom"
        const val NAMEPLATE_TWILIGHT = "twilight"
        const val NAMEPLATE_MOONFLOWER = "moonflower"
        const val NAMEPLATE_NEON_CLOUDS = "neon-clouds"
        const val NAMEPLATE_SUNFLOWER = "sunflower"
        const val NAMEPLATE_CUSTOM = "custom"
        const val DEFAULT_NAMEPLATE = NAMEPLATE_NONE

        const val AVATAR_HIDDEN = 0
        const val MIN_AVATAR_SIZE = 30
        const val MAX_AVATAR_SIZE = 42
        const val AVATAR_SIZE_STEP = 2
        const val DEFAULT_AVATAR_SIZE = 36

        /** Snaps to the slider's grid; anything below its first stop means hidden. */
        fun normalizeAvatarSize(dp: Int): Int = when {
            dp < MIN_AVATAR_SIZE -> AVATAR_HIDDEN
            else -> {
                val clamped = dp.coerceAtMost(MAX_AVATAR_SIZE)
                MIN_AVATAR_SIZE + (clamped - MIN_AVATAR_SIZE) / AVATAR_SIZE_STEP * AVATAR_SIZE_STEP
            }
        }

        const val MIN_PORT = 1
        const val MAX_PORT = 65535

        private val KEY_BASE_URL = stringPreferencesKey("open-ai-base-url")
        private val KEY_API_KEY = stringPreferencesKey("open-ai-api-key")
        private val KEY_API_KEY_ORIGIN = stringPreferencesKey("open-ai-api-key-origin")
        private val KEY_ALLOW_CLEARTEXT = booleanPreferencesKey("allow-cleartext-endpoints")
        private val KEY_RETRIES = intPreferencesKey("request-retries")
        private val KEY_RETRY_FIRST_WAIT = longPreferencesKey("retry-first-wait-ms")
        private val KEY_RETRY_MAX_WAIT = longPreferencesKey("retry-max-wait-ms")
        private val KEY_RETRY_FIXED = booleanPreferencesKey("retry-fixed-interval")
        private val KEY_MODEL = stringPreferencesKey("open-ai-model")
        private val KEY_SYSTEM_PROMPT = stringPreferencesKey("system-prompt")
        private val KEY_REASONING = booleanPreferencesKey("reasoning-enabled")
        private val KEY_THINKING_EFFORT = stringPreferencesKey("thinking-effort")
        private val KEY_THINKING_LEVELS = stringPreferencesKey("thinking-levels")
        private val KEY_SAMPLING = stringPreferencesKey("sampling")
        private val KEY_ENABLED_TOOLS = stringSetPreferencesKey("enabled-tools")
        private val KEY_ASK_TOOLS = stringSetPreferencesKey("ask-tools")
        private val KEY_TOOL_CALL_LIMIT = intPreferencesKey("tool-call-limit")
        private val KEY_EXPORT_MEDIA = booleanPreferencesKey("export-media")
        private val KEY_AUTO_TITLE = booleanPreferencesKey("auto-title")
        private val KEY_REPLAY_REASONING = booleanPreferencesKey("replay-reasoning")
        private val KEY_AUTO_SCROLL = booleanPreferencesKey("auto-scroll")
        private val KEY_ACCENT = intPreferencesKey("accent-color")
        private val KEY_TINT_SURFACES = booleanPreferencesKey("tint-surfaces")
        private val KEY_AVATAR_SIZE = intPreferencesKey("avatar-size")
        private val KEY_USER_NAME = stringPreferencesKey("user-name")
        private val KEY_ASSISTANT_NAME = stringPreferencesKey("assistant-name")
        private val KEY_USER_AVATAR = longPreferencesKey("user-avatar-stamp")
        private val KEY_ASSISTANT_AVATAR = longPreferencesKey("assistant-avatar-stamp")
        private val KEY_NAMEPLATE = stringPreferencesKey("composer-nameplate")
        private val KEY_NAMEPLATE_STAMP = longPreferencesKey("composer-nameplate-stamp")
        private val KEY_PRESETS = stringPreferencesKey("endpoint-presets")
        private val KEY_PROMPT_PRESETS = stringPreferencesKey("system-prompt-presets")
        private val KEY_SCAN_PORT = intPreferencesKey("scan-port")
        private val KEY_SCAN_PREFIX = intPreferencesKey("scan-prefix-length")
        private val KEY_ACTIVE_CHAT = stringPreferencesKey("active-chat")
        private val KEY_MCP_SERVERS = stringPreferencesKey("mcp-servers")
        private val KEY_SEARCH_ENGINES = stringPreferencesKey("web-search-engines")
        private val KEY_SEARCH_ENGINE = stringPreferencesKey("web-search-engine")

        private const val FIELD_ID = "id"
        private const val FIELD_NAME = "name"
        private const val FIELD_BASE_URL = "baseURL"
        private const val FIELD_API_KEY = "apiKey"
        private const val FIELD_MODELS = "models"
        private const val FIELD_URL = "url"
        private const val FIELD_TOKEN = "token"
        private const val FIELD_ENABLED = "enabled"
        private const val FIELD_TOOLS = "tools"
        private const val FIELD_DISABLED_TOOLS = "disabledTools"
        private const val FIELD_TRUSTED = "trusted"
        private const val FIELD_TRUSTED_TOOLS = "trustedTools"
    }
}

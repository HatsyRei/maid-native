package com.hatsyrei.maidnative.ui.settings

import android.net.Uri
import androidx.compose.runtime.Stable
import com.hatsyrei.maidnative.data.prefs.SettingsRepository.EndpointPreset
import com.hatsyrei.maidnative.data.remote.Retry
import com.hatsyrei.maidnative.data.store.AvatarStore
import com.hatsyrei.maidnative.domain.EndpointModels
import com.hatsyrei.maidnative.domain.Modalities
import com.hatsyrei.maidnative.domain.Sampling
import com.hatsyrei.maidnative.domain.Thinking
import com.hatsyrei.maidnative.domain.tools.McpServer
import com.hatsyrei.maidnative.domain.tools.McpToolInfo
import com.hatsyrei.maidnative.domain.tools.SearchEngine
import com.hatsyrei.maidnative.domain.tools.ToolPolicy

/**
 * Everything the settings screen can ask the view model to do. Grouped for the
 * same reason as `ChatActions`: loose lambdas made every section unskippable
 * and spread one feature across three parameter lists.
 */
@Stable
class SettingsActions(
    val setBaseURL: (String) -> Unit,
    val setApiKey: (String) -> Unit,
    val setAllowCleartext: (Boolean) -> Unit,
    val setRetry: (Retry.Policy) -> Unit,
    val setModel: (String) -> Unit,
    val refreshModels: () -> Unit,
    val setThinking: (Thinking) -> Unit,
    val setThinkingLevels: (List<String>) -> Unit,
    val setReplayReasoning: (Boolean) -> Unit,
    val setSampling: (Sampling) -> Unit,
    val setToolPolicies: (Map<String, ToolPolicy>) -> Unit,
    val setToolCallLimit: (Int) -> Unit,
    val setMcpServers: (List<McpServer>) -> Unit,
    val setSearchEngines: (engines: List<SearchEngine>, active: String) -> Unit,
    val listMcpTools: suspend (url: String, token: String) -> List<McpToolInfo>,
    val scan: (port: Int, prefixLength: Int) -> Unit,
    val resetScan: () -> Unit,
    val savePreset: (name: String, baseURL: String, apiKey: String) -> Unit,
    val applyPreset: (EndpointPreset) -> Unit,
    val renamePreset: (id: String, name: String) -> Unit,
    val deletePreset: (String) -> Unit,
    val editEndpointModels: (presetId: String, transform: (EndpointModels) -> EndpointModels) -> Unit,
    val listModels: suspend (EndpointPreset) -> Result<Map<String, Modalities>>,
    val setAccentColor: (Int) -> Unit,
    val setTintSurfaces: (Boolean) -> Unit,
    val setAvatarSize: (Int) -> Unit,
    val setNameplate: (String) -> Unit,
    val importNameplate: (Uri) -> Unit,
    val setUserName: (String) -> Unit,
    val setAssistantName: (String) -> Unit,
    val importAvatar: (AvatarStore.Role, Uri) -> Unit,
    val removeAvatar: (AvatarStore.Role) -> Unit,
    val setExportMedia: (Boolean) -> Unit,
    val setAutoTitle: (Boolean) -> Unit,
    val setAutoScroll: (Boolean) -> Unit,
    val setDefaultSystemPrompt: (String) -> Unit,
    val savePromptPreset: (id: String?, name: String, text: String) -> Unit,
    val deletePromptPreset: (id: String) -> Unit,
)

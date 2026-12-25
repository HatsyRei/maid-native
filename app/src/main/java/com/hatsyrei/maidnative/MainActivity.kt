package com.hatsyrei.maidnative

import android.content.ComponentCallbacks2
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.core.content.IntentCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hatsyrei.maidnative.data.prefs.AppLocale
import com.hatsyrei.maidnative.ui.chat.ChatActions
import com.hatsyrei.maidnative.ui.chat.ChatScreen
import com.hatsyrei.maidnative.ui.chat.ChatViewModel
import com.hatsyrei.maidnative.ui.chat.ShareSheet
import com.hatsyrei.maidnative.ui.chat.clearThumbnailCache
import com.hatsyrei.maidnative.ui.markdown.clearMarkdownParseCache
import com.hatsyrei.maidnative.ui.settings.SettingsActions
import com.hatsyrei.maidnative.ui.settings.ModelProfilesScreen
import com.hatsyrei.maidnative.ui.settings.SettingsScreen
import com.hatsyrei.maidnative.ui.theme.LocalNameplate
import com.hatsyrei.maidnative.ui.theme.MaidNativeTheme
import com.hatsyrei.maidnative.ui.theme.rememberNameplate

class MainActivity : ComponentActivity() {

    private val viewModel: ChatViewModel by viewModels()

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocale.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // A recreated activity still holds the intent it was started with.
        if (savedInstanceState == null) receiveShare(intent)
        setContent {
            val theme by viewModel.theme.collectAsStateWithLifecycle()
            MaidNativeTheme(theme) {
                CompositionLocalProvider(LocalNameplate provides rememberNameplate(theme)) {
                    MaidNativeApp(viewModel)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receiveShare(intent)
    }

    /** Hands content shared from another app to the view model; any other intent is ignored. */
    private fun receiveShare(intent: Intent) {
        // Reopened from Recents, the task replays the share that first started it.
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        // The extras are another app's, so unreadable ones are dropped.
        val uris = runCatching {
            when (intent.action) {
                Intent.ACTION_SEND ->
                    listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
                Intent.ACTION_SEND_MULTIPLE ->
                    IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
                else -> return
            }
        }.getOrDefault(emptyList())
            // A file:// path would be opened as this app, private storage included.
            .filter { it.scheme == ContentResolver.SCHEME_CONTENT }
        val text = runCatching { intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString() }.getOrNull().orEmpty()
        if (uris.isNotEmpty() || text.isNotBlank()) viewModel.receiveShare(uris, text)
    }

    // A grant can be revoked while the app is away, e.g. by deleting the file in a file manager.
    override fun onResume() {
        super.onResume()
        viewModel.refreshGrants()
    }

    /**
     * The markdown parse cache retains up to ~5 MB of AST and was otherwise only
     * dropped on a conversation switch, so a backgrounded app held it for no
     * benefit — raising the odds of being killed and paying a full cold start
     * (and a full reparse) later. Release it as soon as the system signals it
     * wants the memory back; the visible conversation reparses on demand.
     */
    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) {
            clearMarkdownParseCache()
            clearThumbnailCache()
        }
    }
}

/** In navigation order: each one opens from the one before and Back returns to it. */
private enum class Screen { Chat, Settings, Models }

@Composable
private fun MaidNativeApp(viewModel: ChatViewModel) {
    // Lifecycle-aware so a reply streaming in the background drives no recomposition.
    val state by viewModel.state.collectAsStateWithLifecycle()
    // Handed down unread, so only the streaming bubble observes each token.
    val streaming = viewModel.streaming.collectAsStateWithLifecycle()
    var screen by rememberSaveable { mutableStateOf(Screen.Chat) }
    val settings = viewModel.settingsController

    // Remembered once: the point of the holders is that the screens below see a
    // stable instance rather than fresh method references every recomposition.
    val chatActions = remember(viewModel) {
        ChatActions(
            submit = viewModel::submit,
            stop = viewModel::stop,
            attach = viewModel::attach,
            removeAttachment = viewModel::removeAttachment,
            takeSharedText = viewModel::takeSharedText,
            saveAttachment = viewModel::saveAttachment,
            linkFiles = viewModel::linkFiles,
            removePendingFile = viewModel::removePendingFile,
            setPrefill = viewModel::setPrefill,
            unlinkFile = viewModel::unlinkFile,
            relinkFile = viewModel::relinkFile,
            readFile = viewModel::readFile,
            newChat = viewModel::newChat,
            openSettings = { screen = Screen.Settings },
            regenerate = viewModel::regenerate,
            compact = viewModel::compact,
            writeCompaction = viewModel::writeCompaction,
            setContextSize = viewModel::setContextSize,
            setChatThinking = viewModel::setChatThinking,
            dismissError = viewModel::dismissError,
            dismissContextWarning = viewModel::dismissContextWarning,
            deleteMessage = viewModel::deleteMessage,
            edit = viewModel::editMessage,
            revise = viewModel::revise,
            prevBranch = viewModel::prevBranch,
            nextBranch = viewModel::nextBranch,
            selectChat = viewModel::selectChat,
            renameChat = viewModel::renameChat,
            setPinned = viewModel::setPinned,
            setArchived = viewModel::setArchived,
            showArchive = viewModel::showArchive,
            deleteChat = viewModel::deleteChat,
            setSystemPrompt = viewModel::setSystemPrompt,
            savePromptPreset = settings::savePromptPreset,
            deletePromptPreset = settings::deletePromptPreset,
            selectModel = settings::setModel,
            exportFileName = viewModel::exportFileName,
            exportConversation = viewModel::exportConversation,
            importConversations = viewModel::importConversations,
            backupAllChats = viewModel::backupAllChats,
            approveTools = viewModel::approveTools,
        )
    }
    val settingsActions = remember(viewModel) {
        SettingsActions(
            setBaseURL = settings::setBaseURL,
            setApiKey = settings::setApiKey,
            setAllowCleartext = settings::setAllowCleartext,
            setRetry = settings::setRetry,
            setModel = settings::setModel,
            refreshModels = viewModel::refreshModels,
            setThinking = settings::setThinking,
            setThinkingLevels = settings::setThinkingLevels,
            setReplayReasoning = settings::setReplayReasoning,
            setSampling = settings::setSampling,
            setToolPolicies = settings::setToolPolicies,
            setToolCallLimit = settings::setToolCallLimit,
            setMcpServers = settings::setMcpServers,
            setSearchEngines = settings::setSearchEngines,
            listMcpTools = settings::listMcpTools,
            scan = settings::scanEndpoint,
            resetScan = settings::resetScan,
            savePreset = settings::savePreset,
            applyPreset = settings::applyPreset,
            renamePreset = settings::renamePreset,
            deletePreset = settings::deletePreset,
            editEndpointModels = settings::editEndpointModels,
            listModels = settings::listModels,
            setAccentColor = settings::setAccentColor,
            setTintSurfaces = settings::setTintSurfaces,
            setAvatarSize = settings::setAvatarSize,
            setNameplate = settings::setNameplate,
            importNameplate = settings::importNameplate,
            setUserName = settings::setUserName,
            setAssistantName = settings::setAssistantName,
            importAvatar = settings::importAvatar,
            removeAvatar = settings::removeAvatar,
            setExportMedia = settings::setExportMedia,
            setAutoTitle = settings::setAutoTitle,
            setAutoScroll = settings::setAutoScroll,
            setDefaultSystemPrompt = settings::setDefaultSystemPrompt,
            savePromptPreset = settings::savePromptPreset,
            deletePromptPreset = settings::deletePromptPreset,
        )
    }

    // `AnimatedContent` disposes the outgoing screen once the transition ends,
    // which would otherwise discard everything the screen held in
    // `rememberSaveable` — most visibly the chat list's scroll position, since
    // `rememberLazyListState` is saveable-backed. Providing a
    // `SaveableStateHolder` per screen keeps that state across the swap.
    val screenState = rememberSaveableStateHolder()

    AnimatedContent(
        targetState = screen,
        transitionSpec = {
            // A deeper screen slides in from the right; going back slides it away
            // to the right while the one below eases back in from a slight left offset.
            if (targetState.ordinal > initialState.ordinal) {
                (slideInHorizontally { it } + fadeIn()) togetherWith
                    (slideOutHorizontally { -it / 5 } + fadeOut())
            } else {
                (slideInHorizontally { -it / 5 } + fadeIn()) togetherWith
                    (slideOutHorizontally { it } + fadeOut())
            }
        },
        label = "screen",
    ) { target ->
        // Keyed by name rather than the enum itself: the holder's saved map is
        // written into the activity's Bundle, so its keys must be types the
        // Bundle can store.
        screenState.SaveableStateProvider(target.name) {
            val promptPresets by settings.promptPresets.collectAsStateWithLifecycle()
            when (target) {
                Screen.Chat -> ChatScreen(
                    state = state,
                    streaming = streaming,
                    actions = chatActions,
                    promptPresets = promptPresets,
                )

                Screen.Settings -> {
                    BackHandler { screen = Screen.Chat }
                    val presets by settings.presets.collectAsStateWithLifecycle()
                    val mcpServers by settings.mcpServers.collectAsStateWithLifecycle()
                    val searchEngines by settings.searchEngines.collectAsStateWithLifecycle()
                    SettingsScreen(
                        state = state,
                        presets = presets,
                        promptPresets = promptPresets,
                        mcpServers = mcpServers,
                        searchEngines = searchEngines,
                        actions = settingsActions,
                        onBack = { screen = Screen.Chat },
                        onOpenModels = { screen = Screen.Models },
                    )
                }

                Screen.Models -> {
                    BackHandler { screen = Screen.Settings }
                    val presets by settings.presets.collectAsStateWithLifecycle()
                    ModelProfilesScreen(
                        presets = presets,
                        activeBaseURL = state.settings.baseURL,
                        activeApiKey = state.settings.apiKey,
                        globalLevels = state.settings.thinkingLevels,
                        onEdit = settingsActions.editEndpointModels,
                        listModels = settingsActions.listModels,
                        onBack = { screen = Screen.Settings },
                    )
                }
            }
        }
    }
    // Over whichever screen is open, so cancelling leaves the user where they were.
    val share = state.share
    if (share != null && state.loaded) {
        ShareSheet(
            share = share,
            state = state,
            onAccept = { rootId, model ->
                viewModel.acceptShare(rootId, model)
                screen = Screen.Chat
            },
            onChange = viewModel::updateShare,
            onDismiss = viewModel::dismissShare,
        )
    }
}

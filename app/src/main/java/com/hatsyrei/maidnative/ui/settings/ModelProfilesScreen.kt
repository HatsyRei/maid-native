package com.hatsyrei.maidnative.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.hatsyrei.maidnative.R
import com.hatsyrei.maidnative.data.prefs.SettingsRepository.EndpointPreset
import com.hatsyrei.maidnative.domain.ContextLimit
import com.hatsyrei.maidnative.domain.EndpointModels
import com.hatsyrei.maidnative.domain.ModelProfile
import com.hatsyrei.maidnative.domain.Thinking
import com.hatsyrei.maidnative.ui.chat.BelowAnchorPositionProvider
import com.hatsyrei.maidnative.ui.chat.ConfirmDialog
import com.hatsyrei.maidnative.ui.chat.MenuOption
import com.hatsyrei.maidnative.ui.chat.MenuPopup
import com.hatsyrei.maidnative.ui.chat.filterModels
import com.hatsyrei.maidnative.ui.common.AppDialog
import com.hatsyrei.maidnative.ui.common.ScrollThumb
import com.hatsyrei.maidnative.ui.common.TextInputDialog
import com.hatsyrei.maidnative.ui.common.scrollIndicator
import com.hatsyrei.maidnative.ui.icons.AddIcon
import com.hatsyrei.maidnative.ui.icons.PsychologyIcon
import com.hatsyrei.maidnative.ui.icons.SelectAllIcon
import com.hatsyrei.maidnative.ui.icons.VisibilityIcon
import com.hatsyrei.maidnative.ui.icons.VisibilityOffIcon

/** Which cell of a row is being edited. */
private sealed interface Editing {
    val id: String

    data class Name(override val id: String) : Editing
    data class Context(override val id: String) : Editing
    data class Levels(override val id: String) : Editing
    data class Remove(override val id: String) : Editing
}

/**
 * The per-model settings of one saved endpoint at a time. The page itself
 * does not scroll: the endpoint sits on top, the table fills the middle and
 * scrolls on its own, and the actions and whitelist mode stay at the bottom.
 * Each cell opens its own editor and every edit is written as it is made. A
 * long press on a row starts a selection, for hiding, showing or removing
 * many rows at once.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ModelProfilesScreen(
    presets: List<EndpointPreset>,
    activeBaseURL: String,
    activeApiKey: String,
    globalLevels: List<String>,
    onEdit: (presetId: String, transform: (EndpointModels) -> EndpointModels) -> Unit,
    listModels: suspend (EndpointPreset) -> Result<List<String>>,
    onBack: () -> Unit,
) {
    var selectedId by rememberSaveable {
        mutableStateOf((presets.firstOrNull { it.matches(activeBaseURL, activeApiKey) } ?: presets.firstOrNull())?.id)
    }
    val preset = presets.firstOrNull { it.id == selectedId } ?: presets.firstOrNull()
    // Null while the endpoint is being asked.
    var listing by remember(preset?.id) { mutableStateOf<Result<List<String>>?>(null) }
    LaunchedEffect(preset?.id) { if (preset != null) listing = listModels(preset) }
    var editing by remember { mutableStateOf<Editing?>(null) }
    var adding by remember { mutableStateOf(false) }
    var removingSelected by remember { mutableStateOf(false) }
    // Keyed so one endpoint's filter text and selection do not carry over to the next.
    val query = remember(preset?.id) { TextFieldState() }
    var picked by rememberSaveable(preset?.id) { mutableStateOf(emptyList<String>()) }

    var searching by rememberSaveable { mutableStateOf(false) }
    BackHandler(searching) {
        searching = false
        query.clearText()
    }

    val profiles = preset?.models?.profiles.orEmpty()
    // A row removed while picked drops out of the selection with it.
    val selected = remember(picked, profiles) { picked.filterTo(LinkedHashSet()) { it in profiles } }
    val selecting = selected.isNotEmpty()
    BackHandler(selecting) { picked = emptyList() }
    // Newest first, so a row just added is the one in view.
    val ids = remember(profiles) { profiles.keys.reversed() }
    val names = remember(preset?.models) { preset?.models?.names.orEmpty() }
    val shown = filterModels(ids, query.text.toString(), names)

    val listed = remember(listing) { listing?.getOrNull()?.toSet() }
    // Held so the bar fading out on leaving a selection keeps its count instead of reading 0.
    var lastCount by remember { mutableIntStateOf(0) }
    if (selecting) lastCount = selected.size

    Scaffold(
        topBar = {
            AnimatedContent(
                targetState = selecting,
                transitionSpec = { fadeIn(tween(BAR_FADE_MS)) togetherWith fadeOut(tween(BAR_FADE_MS)) },
                label = "modelsTopBar",
            ) { inSelection ->
                if (inSelection) {
                    TopAppBar(
                        title = { Text(pluralStringResource(R.plurals.models_selected, lastCount, lastCount)) },
                        navigationIcon = {
                            IconButton(onClick = { picked = emptyList() }) {
                                Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.action_close))
                            }
                        },
                        actions = {
                            val all = shown.isNotEmpty() && selected.containsAll(shown)
                            SelectAllButton(all) {
                                picked = if (all) (selected - shown.toSet()).toList() else (selected + shown).toList()
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        ),
                    )
                } else {
                    TopAppBar(
                        title = {
                            if (searching) SearchField(query) else Text(stringResource(R.string.models_title))
                        },
                        navigationIcon = {
                            // While searching, back closes the search rather than the page.
                            IconButton(
                                onClick = {
                                    if (searching) {
                                        searching = false
                                        query.clearText()
                                    } else {
                                        onBack()
                                    }
                                },
                            ) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                            }
                        },
                        actions = {
                            if (searching) {
                                if (query.text.isNotEmpty()) {
                                    IconButton(onClick = { query.clearText() }) {
                                        Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.models_search_clear))
                                    }
                                }
                            } else {
                                if (profiles.isNotEmpty()) {
                                    IconButton(onClick = { searching = true }) {
                                        Icon(Icons.Filled.Search, contentDescription = stringResource(R.string.models_search))
                                    }
                                }
                                // Needs the endpoint's list, so it waits for it.
                                if (preset != null) {
                                    IconButton(onClick = { adding = true }, enabled = listed != null) {
                                        Icon(AddIcon, contentDescription = stringResource(R.string.models_add))
                                    }
                                }
                            }
                        },
                    )
                }
            }
        },
    ) { padding ->
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .consumeWindowInsets(padding)
                .imePadding()
                .padding(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 16.dp),
        ) {
            if (preset == null) {
                Text(
                    stringResource(R.string.models_no_presets),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                return@Column
            }
            Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxWidth()) {
                EndpointPicker(presets, preset, loading = listing == null, onSelect = { selectedId = it.id })
            }
            listing?.exceptionOrNull()?.let {
                Text(
                    it.message ?: it.toString(),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            ProfileTable(
                profiles = profiles,
                shown = shown,
                empty = profiles.isEmpty(),
                listed = listed,
                selected = selected,
                onToggleHidden = { id -> onEdit(preset.id) { m -> m.update(id) { it.copy(hidden = !it.hidden) } } },
                onPick = { id -> picked = if (id in selected) (selected - id).toList() else (selected + id).toList() },
                onCell = { editing = it },
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            )
            // Slides up above the switch while a selection is open. Text only, so three fit across a phone.
            AnimatedVisibility(
                visible = selecting,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut(),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ActionButton(stringResource(R.string.models_hide_confirm), Modifier.weight(1f)) {
                        onEdit(preset.id) { it.setHidden(selected, true) }
                    }
                    ActionButton(stringResource(R.string.models_show_action), Modifier.weight(1f)) {
                        onEdit(preset.id) { it.setHidden(selected, false) }
                    }
                    ActionButton(stringResource(R.string.models_remove), Modifier.weight(1f), danger = true) {
                        removingSelected = true
                    }
                }
            }
            SwitchRow(
                title = stringResource(R.string.models_whitelist),
                summary = stringResource(R.string.models_whitelist_summary),
                checked = preset.models.onlyConfigured,
                onCheckedChange = { on -> onEdit(preset.id) { it.copy(onlyConfigured = on) } },
            )
        }
    }

    if (preset == null) return
    val edit: (transform: (EndpointModels) -> EndpointModels) -> Unit = { onEdit(preset.id, it) }
    val profile = editing?.let { profiles[it.id] } ?: ModelProfile()
    when (val e = editing) {
        is Editing.Name -> TextInputDialog(
            title = stringResource(R.string.models_name_title),
            initial = profile.displayName.orEmpty(),
            confirmLabel = stringResource(R.string.action_save),
            onDismiss = { editing = null },
            onConfirm = { name ->
                edit { m -> m.update(e.id) { it.copy(displayName = EndpointModels.cleanName(name)) } }
                editing = null
            },
            description = stringResource(R.string.models_name_description),
            valid = { true },
            neutralButton = {
                TextButton(onClick = { editing = Editing.Remove(e.id) }) {
                    Text(stringResource(R.string.models_remove), color = MaterialTheme.colorScheme.error)
                }
            },
        )
        is Editing.Context -> TextInputDialog(
            title = stringResource(R.string.properties_context_size),
            initial = profile.contextSize?.toString().orEmpty(),
            confirmLabel = stringResource(R.string.action_save),
            onDismiss = { editing = null },
            onConfirm = { text ->
                edit { m -> m.update(e.id) { it.copy(contextSize = ContextLimit.parse(text)) } }
                editing = null
            },
            description = stringResource(R.string.models_context_description),
            placeholder = stringResource(R.string.context_size_none),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            valid = { it.isEmpty() || ContextLimit.parse(it) != null },
        )
        is Editing.Levels -> LevelsDialog(
            model = e.id,
            levels = profile.levels,
            globalLevels = globalLevels,
            onDismiss = { editing = null },
            onConfirm = { levels ->
                edit { m -> m.update(e.id) { it.copy(levels = levels) } }
                editing = null
            },
        )
        is Editing.Remove -> ConfirmDialog(
            title = stringResource(R.string.models_remove_title),
            message = stringResource(R.string.models_remove_message, preset.models.label(e.id)),
            onDismiss = { editing = null },
            onConfirm = {
                edit { it.remove(e.id) }
                editing = null
            },
        )
        null -> Unit
    }
    if (removingSelected) {
        ConfirmDialog(
            title = stringResource(R.string.models_remove_many_title),
            message = pluralStringResource(R.plurals.models_remove_many, selected.size, selected.size),
            onDismiss = { removingSelected = false },
            onConfirm = {
                val ids = selected.toList()
                edit { it.remove(ids) }
                picked = emptyList()
                removingSelected = false
            },
        )
    }
    if (adding) {
        val unconfigured = listing?.getOrNull().orEmpty().filter { it !in profiles }
        AddModelsDialog(
            models = unconfigured,
            onDismiss = { adding = false },
            onConfirm = { ids ->
                edit { it.add(ids) }
                adding = false
            },
        )
    }
}

@Composable
private fun ActionButton(
    label: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    FilledTonalButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        contentPadding = if (icon != null) ButtonDefaults.ButtonWithIconContentPadding else PaddingValues(horizontal = 12.dp),
        colors = if (danger) {
            ButtonDefaults.filledTonalButtonColors(containerColor = colors.errorContainer, contentColor = colors.onErrorContainer)
        } else {
            ButtonDefaults.filledTonalButtonColors()
        },
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The saved endpoints by name; a spinner stands in for the arrow while the chosen one is asked for its models. */
@Composable
private fun EndpointPicker(
    presets: List<EndpointPreset>,
    selected: EndpointPreset,
    loading: Boolean,
    onSelect: (EndpointPreset) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        Surface(
            onClick = { open = true },
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(start = 20.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
            ) {
                Text(
                    selected.name,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(start = 4.dp).size(24.dp)) {
                    if (loading) {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
                    }
                }
            }
        }
        // The model picker's menu: centred below the pill, sized to the longest name, the chosen one tinted.
        val density = LocalDensity.current
        val provider = remember(density) {
            with(density) { BelowAnchorPositionProvider(4.dp.roundToPx(), MENU_MARGIN.roundToPx()) }
        }
        val maxWidth = with(density) { LocalWindowInfo.current.containerSize.width.toDp() } - MENU_MARGIN * 2
        MenuPopup(
            expanded = open,
            popupPositionProvider = provider,
            transformOrigin = TransformOrigin(0.5f, 0f),
            onDismissRequest = { open = false },
            modifier = Modifier
                .width(IntrinsicSize.Max)
                .widthIn(min = MENU_MIN_WIDTH.coerceAtMost(maxWidth), max = maxWidth),
        ) {
            val scroll = rememberScrollState()
            Column(
                modifier = Modifier
                    .heightIn(max = 320.dp)
                    .scrollIndicator(scroll, ScrollThumb.color)
                    .verticalScroll(scroll),
            ) {
                presets.forEach { preset ->
                    MenuOption(
                        text = preset.name,
                        textColor = if (preset.id == selected.id) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        onClick = {
                            open = false
                            onSelect(preset)
                        },
                    )
                }
            }
        }
    }
}

// The model column takes what is left; the others are as narrow as their content.
private val CONTEXT_WIDTH = 56.dp
private val EFFORT_WIDTH = 44.dp
private val VISIBLE_WIDTH = 40.dp
private val ROW_MIN_HEIGHT = 32.dp
private val MENU_MIN_WIDTH = 200.dp
private val MENU_MARGIN = 16.dp
private const val BAR_FADE_MS = 150

/** A filter field shows once there are more rows than this. */
private const val FILTER_THRESHOLD = 8

/**
 * The rows under a fixed header, scrolling within whatever height the page
 * leaves them. The header and the rows share one layout (a 4dp lead, the
 * model column's own 4dp padding, then the fixed columns) so they line up.
 */
@Composable
private fun ProfileTable(
    profiles: Map<String, ModelProfile>,
    shown: List<String>,
    empty: Boolean,
    listed: Set<String>?,
    selected: Set<String>,
    onToggleHidden: (String) -> Unit,
    onPick: (String) -> Unit,
    onCell: (Editing) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Surface(shape = RoundedCornerShape(12.dp), color = colors.surfaceContainerLow, modifier = modifier) {
        if (empty) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize().padding(24.dp)) {
                Text(
                    stringResource(R.string.models_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
            return@Surface
        }
        Column(Modifier.padding(4.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(start = 4.dp, top = 4.dp, bottom = 4.dp),
            ) {
                HeaderCell(stringResource(R.string.models_col_model), TextAlign.Start, Modifier.weight(1f).padding(horizontal = 4.dp))
                HeaderCell(stringResource(R.string.models_col_context), TextAlign.Center, Modifier.width(CONTEXT_WIDTH))
                HeaderCell(stringResource(R.string.models_col_effort), TextAlign.Center, Modifier.width(EFFORT_WIDTH))
                Box(Modifier.width(VISIBLE_WIDTH))
            }
            val listState = rememberLazyListState()
            LazyColumn(
                state = listState,
                verticalArrangement = Arrangement.spacedBy(2.dp),
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .scrollIndicator(listState, ScrollThumb.color),
            ) {
                items(shown, key = { it }) { id ->
                    ProfileRow(
                        id = id,
                        profile = profiles.getValue(id),
                        // Unknown until the endpoint answers; no marker rather than a wrong one.
                        unlisted = listed != null && id !in listed,
                        selecting = selected.isNotEmpty(),
                        selected = id in selected,
                        onToggleHidden = { onToggleHidden(id) },
                        onPick = { onPick(id) },
                        onEdit = onCell,
                    )
                }
            }
            if (shown.isEmpty()) {
                Text(
                    stringResource(R.string.chat_no_matching_models),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.padding(12.dp),
                )
            }
        }
    }
}

@Composable
private fun HeaderCell(text: String, align: TextAlign, modifier: Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = align,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
    )
}

/**
 * Name over id on the left, which edits the name; then the context cell, the
 * effort cell (an icon, lit while the model has its own levels) and the
 * visibility toggle. In the app's smallest text, with cells as tall as the row
 * rather than full touch targets, so many rows fit. A long press on the name
 * starts a selection; while one is open, a tap anywhere on a row picks or
 * drops it, the highlight showing which, and the cells stay put.
 */
@Composable
private fun ProfileRow(
    id: String,
    profile: ModelProfile,
    unlisted: Boolean,
    selecting: Boolean,
    selected: Boolean,
    onToggleHidden: () -> Unit,
    onPick: () -> Unit,
    onEdit: (Editing) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val unset = stringResource(R.string.models_unset)
    val text = MaterialTheme.typography.labelSmall
    val rowColor by animateColorAsState(
        if (selected) colors.secondaryContainer else colors.surfaceContainerHighest,
        label = "rowColor",
    )
    Surface(shape = RoundedCornerShape(6.dp), color = rowColor) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .height(IntrinsicSize.Min)
                .heightIn(min = ROW_MIN_HEIGHT)
                .then(
                    if (selecting) {
                        Modifier.toggleable(value = selected, role = Role.Checkbox, onValueChange = { onPick() })
                    } else {
                        Modifier
                    },
                )
                .padding(start = 4.dp),
        ) {
            Column(
                verticalArrangement = Arrangement.Center,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(4.dp))
                    .then(
                        // Left off while selecting: even disabled, a clickable takes the tap from the row.
                        if (selecting) {
                            Modifier
                        } else {
                            Modifier.combinedClickable(
                                onClick = { onEdit(Editing.Name(id)) },
                                onLongClick = onPick,
                                onLongClickLabel = stringResource(R.string.models_select),
                            )
                        },
                    )
                    .alpha(if (profile.hidden) 0.5f else 1f)
                    .padding(horizontal = 4.dp, vertical = 4.dp),
            ) {
                Text(
                    profile.displayName ?: id,
                    style = text,
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = if (profile.displayName == null) TextOverflow.MiddleEllipsis else TextOverflow.Ellipsis,
                )
                val detail = listOfNotNull(
                    id.takeIf { profile.displayName != null },
                    stringResource(R.string.models_not_listed).takeIf { unlisted },
                ).joinToString(" · ")
                if (detail.isNotEmpty()) {
                    Text(
                        detail,
                        style = text.copy(fontFamily = FontFamily.Monospace),
                        color = if (unlisted) colors.error else colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.MiddleEllipsis,
                    )
                }
            }
            CellBox(width = CONTEXT_WIDTH, enabled = !selecting, onClick = { onEdit(Editing.Context(id)) }) {
                Text(
                    profile.contextSize?.let(::compactTokens) ?: unset,
                    style = text,
                    color = if (profile.contextSize != null) colors.onSurface else colors.onSurfaceVariant,
                    maxLines = 1,
                )
            }
            val levels = profile.levels
            val effort = when {
                levels == null -> stringResource(R.string.models_levels_unset)
                levels.isEmpty() -> stringResource(R.string.models_levels_set, stringResource(R.string.models_levels_none))
                else -> stringResource(R.string.models_levels_set, levels.joinToString(", "))
            }
            CellBox(
                width = EFFORT_WIDTH,
                enabled = !selecting,
                onClick = { onEdit(Editing.Levels(id)) },
                modifier = Modifier.semantics { contentDescription = effort },
            ) {
                // Lit while the model has its own levels, faint while it follows the global ones.
                Icon(
                    PsychologyIcon,
                    contentDescription = null,
                    tint = if (levels != null) colors.primary else colors.onSurfaceVariant.copy(alpha = 0.35f),
                    modifier = Modifier.size(16.dp),
                )
            }
            CellBox(width = VISIBLE_WIDTH, enabled = !selecting, onClick = onToggleHidden) {
                Icon(
                    if (profile.hidden) VisibilityOffIcon else VisibilityIcon,
                    contentDescription = stringResource(
                        if (profile.hidden) R.string.models_show else R.string.models_hide,
                    ),
                    tint = if (profile.hidden) colors.onSurfaceVariant.copy(alpha = 0.6f) else colors.onSurfaceVariant,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

/**
 * One tappable cell, as tall as its row and centred under its header. Disabled,
 * it has no click handling at all, so the tap reaches the row: a disabled
 * clickable would still swallow it.
 */
@Composable
private fun CellBox(
    width: Dp,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .width(width)
            .fillMaxHeight()
            .clip(RoundedCornerShape(4.dp))
            .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier),
    ) { content() }
}

/** The top bar's search: the filter text in place of the title, focused as it opens. */
@Composable
private fun SearchField(state: TextFieldState) {
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    LaunchedEffect(Unit) { focus.requestFocus() }
    val colors = MaterialTheme.colorScheme
    val style = MaterialTheme.typography.bodyLarge
    BasicTextField(
        state = state,
        lineLimits = TextFieldLineLimits.SingleLine,
        textStyle = style.copy(color = colors.onSurface),
        cursorBrush = SolidColor(colors.primary),
        keyboardOptions = KeyboardOptions(
            autoCorrectEnabled = false,
            capitalization = KeyboardCapitalization.None,
            imeAction = ImeAction.Search,
        ),
        onKeyboardAction = { focusManager.clearFocus() },
        decorator = { field ->
            Box(contentAlignment = Alignment.CenterStart) {
                if (state.text.isEmpty()) {
                    Text(stringResource(R.string.models_search), style = style, color = colors.onSurfaceVariant)
                }
                field()
            }
        },
        modifier = Modifier
            .fillMaxWidth()
            .focusRequester(focus),
    )
}

/** 131072 → "128k", 200000 → "200k": binary sizes in binary units, the rest in decimal. */
internal fun compactTokens(n: Int): String = when {
    n >= 1 shl 20 && n % (1 shl 20) == 0 -> "${n shr 20}M"
    n >= 1_000_000 && n % 1_000_000 == 0 -> "${n / 1_000_000}M"
    n >= 1024 && n % 1024 == 0 -> "${n shr 10}k"
    n >= 1000 -> "${(n + 500) / 1000}k"
    else -> n.toString()
}

/**
 * A model's own effort levels, switched on from the title. Off, it follows the
 * levels under Thinking → Advanced (and a chat's own choice), which show
 * greyed below; switching on starts from a copy of them, which is usually
 * the shortest way to the model's list.
 */
@Composable
private fun LevelsDialog(
    model: String,
    levels: List<String>?,
    globalLevels: List<String>,
    onDismiss: () -> Unit,
    onConfirm: (List<String>?) -> Unit,
) {
    var own by remember { mutableStateOf(levels != null) }
    val start = levels ?: globalLevels
    var nextId by remember { mutableIntStateOf(start.size) }
    val drafts = rememberLevelDrafts(start)
    val global = rememberLevelDrafts(globalLevels)
    val title = stringResource(R.string.models_levels_title)
    AppDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, modifier = Modifier.weight(1f))
                Switch(
                    checked = own,
                    onCheckedChange = { own = it },
                    modifier = Modifier.semantics { contentDescription = title },
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    model,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.MiddleEllipsis,
                )
                if (own) {
                    LevelEditor(drafts, newId = { nextId++ })
                } else {
                    // The levels in force, shown but not editable here.
                    Box(Modifier.alpha(0.38f)) {
                        LevelEditor(global, newId = { 0 })
                        Box(
                            Modifier
                                .matchParentSize()
                                .pointerInput(Unit) {
                                    awaitPointerEventScope {
                                        while (true) awaitPointerEvent().changes.forEach { it.consume() }
                                    }
                                }
                                .clearAndSetSemantics { },
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(if (own) Thinking.clean(drafts.map { it.text }) else null) }) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

/** Picks every row in view, or drops them all once all are picked; lit while they are. */
@Composable
private fun SelectAllButton(all: Boolean, onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(
            SelectAllIcon,
            contentDescription = stringResource(if (all) R.string.models_select_none else R.string.models_select_all),
            tint = if (all) MaterialTheme.colorScheme.primary else LocalContentColor.current,
        )
    }
}

/**
 * Picks models the endpoint lists that have no row yet, to give them rows to
 * fill in. The title holds search, which opens a filter field, and select
 * all, which picks what the filter shows. Hiding many at once is done from the
 * table's selection, or by whitelist mode, which hides everything without a row.
 */
@Composable
private fun AddModelsDialog(
    models: List<String>,
    onDismiss: () -> Unit,
    onConfirm: (ids: List<String>) -> Unit,
) {
    val picked: SnapshotStateList<String> = remember { emptyList<String>().toMutableStateList() }
    val query = rememberTextFieldState()
    var searching by remember { mutableStateOf(false) }
    val shown = filterModels(models, query.text.toString())
    val allPicked = shown.isNotEmpty() && picked.containsAll(shown)
    AppDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.models_add), modifier = Modifier.weight(1f))
                if (models.isNotEmpty()) {
                    IconButton(
                        onClick = {
                            searching = !searching
                            if (!searching) query.clearText()
                        },
                    ) {
                        Icon(
                            if (searching) Icons.Filled.Close else Icons.Filled.Search,
                            contentDescription = stringResource(
                                if (searching) R.string.models_search_clear else R.string.models_search,
                            ),
                        )
                    }
                    SelectAllButton(allPicked) {
                        if (allPicked) picked.removeAll(shown.toSet()) else picked += shown.filter { it !in picked }
                    }
                }
            }
        },
        text = {
            if (models.isEmpty()) {
                Text(
                    stringResource(R.string.models_add_none),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                return@AppDialog
            }
            Column {
                if (searching) {
                    val focus = remember { FocusRequester() }
                    LaunchedEffect(Unit) { focus.requestFocus() }
                    OutlinedTextField(
                        state = query,
                        placeholder = { Text(stringResource(R.string.models_filter)) },
                        lineLimits = TextFieldLineLimits.SingleLine,
                        textStyle = MaterialTheme.typography.bodyMedium,
                        keyboardOptions = KeyboardOptions(
                            autoCorrectEnabled = false,
                            capitalization = KeyboardCapitalization.None,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 4.dp)
                            .focusRequester(focus),
                    )
                }
                shown.forEach { id ->
                    CheckRow(
                        text = id,
                        checked = id in picked,
                        onToggle = { if (id in picked) picked.remove(id) else picked += id },
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(picked.toList()) }, enabled = picked.isNotEmpty()) {
                Text(stringResource(R.string.models_add_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

/** One model to pick: a single tight line, shortened in the middle so the quantisation at the end stays readable. */
@Composable
private fun CheckRow(text: String, checked: Boolean, onToggle: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(4.dp))
            .toggleable(value = checked, role = Role.Checkbox, onValueChange = { onToggle() })
            .padding(vertical = 6.dp),
    ) {
        Checkbox(checked = checked, onCheckedChange = null, modifier = Modifier.padding(start = 4.dp, end = 12.dp))
        Text(
            text,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 1,
            overflow = TextOverflow.MiddleEllipsis,
        )
    }
}

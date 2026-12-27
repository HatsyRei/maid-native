package com.hatsyrei.maidnative.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import com.hatsyrei.maidnative.R
import com.hatsyrei.maidnative.domain.ChatList
import com.hatsyrei.maidnative.domain.ConversationDefaults
import com.hatsyrei.maidnative.ui.common.SheetListItem
import com.hatsyrei.maidnative.ui.icons.AddIcon
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

/**
 * Asks where content shared from another app goes: a model, then a tap on New
 * chat or on one of the existing chats, folded away until asked for. Models the endpoint says cannot take it are left out. The current model
 * is preselected if it can; otherwise the user picks, rather than the app
 * quietly switching to one that may take a server a while to load.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ShareSheet(
    share: Share,
    state: ChatUiState,
    /** A null root is a new chat; a null model keeps the current one. */
    onAccept: (rootId: String?, model: String?) -> Unit,
    /** The share with a file or its text taken off. */
    onChange: (Share) -> Unit,
    onDismiss: () -> Unit,
) {
    val listed = rememberShownModels(state)
    val models = remember(share, listed, state.modalities, state.endpointModels) {
        share.models(listed, state::modalitiesOf)
    }
    var picked by remember { mutableStateOf<String?>(null) }
    val current = state.settings.model
    val model = picked?.takeIf { it in models } ?: current.takeIf { it in models } ?: models.singleOrNull()
    // Without a list there is nothing to choose from; the current model stays.
    val offline = state.models.isEmpty() && !state.refreshingModels
    val ready = model != null || offline

    val sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded))
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        // Kept off the status bar from outside. The default pads the content by however much
        // of the bar it covers, so a tall sheet changes height as it is dragged.
        modifier = Modifier
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
            .releaseWhenStuck(sheetState),
        sheetState = sheetState,
        contentWindowInsets = { BottomSheetDefaults.standardWindowInsets },
    ) {
        Column(Modifier.navigationBarsPadding()) {
            Text(
                text = stringResource(R.string.share_title),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 12.dp),
            )
            ShareChips(share, onChange)
            if (share.files.any { it.kind == null }) SheetNote(stringResource(R.string.share_unsupported))
            if (share.empty) return@Column

            when {
                models.isNotEmpty() -> Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.share_choose_model),
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.padding(end = 16.dp),
                    )
                    ModelSelector(
                        models = models,
                        selected = model.orEmpty(),
                        onSelect = { picked = it },
                        names = state.endpointModels.names,
                    )
                }
                state.models.isNotEmpty() -> SheetNote(
                    stringResource(R.string.share_no_model),
                    color = MaterialTheme.colorScheme.error,
                )
                offline -> SheetNote(stringResource(R.string.share_models_unavailable))
                else -> SheetNote(stringResource(R.string.share_models_loading))
            }
            HorizontalDivider(Modifier.padding(top = 4.dp))

            val roots = remember(state.mappings) { ChatList.main(state.mappings) }
            val defaultTitle = stringResource(R.string.drawer_default_chat_title)
            var expanded by rememberSaveable { mutableStateOf(false) }
            SheetListItem(
                onClick = { onAccept(null, model) },
                enabled = ready,
                leadingContent = { Icon(AddIcon, contentDescription = null) },
            ) {
                Text(stringResource(R.string.drawer_new_chat))
            }
            if (roots.isNotEmpty()) {
                val turn by animateFloatAsState(if (expanded) 180f else 0f, label = "existingArrow")
                SheetListItem(
                    onClick = { expanded = !expanded },
                    // Tells a screen reader whether the list is open.
                    modifier = Modifier.semantics {
                        if (expanded) {
                            collapse { expanded = false; true }
                        } else {
                            expand { expanded = true; true }
                        }
                    },
                    leadingContent = {
                        Icon(
                            Icons.Filled.KeyboardArrowDown,
                            contentDescription = null,
                            modifier = Modifier.graphicsLayer { rotationZ = turn },
                        )
                    },
                ) {
                    Text(stringResource(R.string.share_existing))
                }
            }
            AnimatedVisibility(visible = expanded && roots.isNotEmpty()) {
                LazyColumn(modifier = Modifier.nestedScroll(KeepScroll).heightIn(max = 280.dp)) {
                    items(roots, key = { it.id }) { root ->
                        ChatRow(
                            title = chatTitle(root).let { if (it == ConversationDefaults.CHAT_TITLE) defaultTitle else it },
                            enabled = ready,
                            onClick = { onAccept(root.id, model) },
                        )
                    }
                }
            }
        }
    }
}

/** Keeps what a list does not scroll itself, so pulling past its top does not drag the sheet closed. */
private object KeepScroll : NestedScrollConnection {
    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset = available

    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity = available
}

/**
 * Works around a Compose bug (foundation 1.13.1): a sheet that changes height
 * while dragged or settling reports an animation that never ends, and takes
 * every touch for itself until it is closed. A real animation moves on every
 * frame, so one standing still is a stuck one, which [SheetState.expand] ends.
 * Only once the sheet is back in place: sooner would cut off a finger still
 * dragging it, and the sheet could then settle closed. SPEC.md, under
 * Dependencies / tech debt, says how to tell when this can go.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Modifier.releaseWhenStuck(sheetState: SheetState): Modifier {
    // The sheet's offset when fully open: it rests on the bottom edge.
    var openOffset by remember { mutableIntStateOf(0) }
    LaunchedEffect(sheetState) {
        snapshotFlow {
            if (sheetState.isAnimationRunning) sheetState.requireOffset().takeIf { it < openOffset + 1 } else null
        }.collectLatest { offset ->
            if (offset == null) return@collectLatest
            delay(STUCK_AFTER_MS)
            sheetState.expand()
        }
    }
    return layout { measurable, constraints ->
        val placeable = measurable.measure(constraints)
        openOffset = constraints.maxHeight - placeable.height
        layout(placeable.width, placeable.height) { placeable.place(0, 0) }
    }
}

private const val STUCK_AFTER_MS = 150L

/** Shorter than a [SheetListItem], as there can be many; indented to line up with the labels above. */
@Composable
private fun ChatRow(title: String, enabled: Boolean, onClick: () -> Unit) {
    val color = MaterialTheme.colorScheme.onSurface
    Text(
        text = title,
        style = MaterialTheme.typography.bodyMedium,
        color = if (enabled) color else color.copy(alpha = 0.38f),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(start = 56.dp, end = 24.dp, top = 12.dp, bottom = 12.dp),
    )
}

/**
 * What is being shared, each removable. Files that cannot be attached are red
 * and come first, so a long list does not hide them.
 */
@Composable
private fun ShareChips(share: Share, onChange: (Share) -> Unit) {
    FlowRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 8.dp)
            // About three rows, so many files leave the chats in reach.
            .heightIn(max = 112.dp)
            .nestedScroll(KeepScroll)
            .verticalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        for (file in share.files.sortedBy { it.kind != null }) {
            val refused = file.kind == null
            RemovableChip(
                label = file.name,
                removeDescription = stringResource(R.string.chat_remove_item, file.name),
                onRemove = { onChange(share.copy(files = share.files - file)) },
                color = if (refused) {
                    MaterialTheme.colorScheme.errorContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHighest
                },
                contentColor = if (refused) {
                    MaterialTheme.colorScheme.onErrorContainer
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                // Not told apart by colour alone.
                leadingIcon = if (refused) Icons.Filled.Warning else null,
            )
        }
        val text = share.text.trim()
        if (text.isNotEmpty()) {
            RemovableChip(
                label = text.replace('\n', ' '),
                removeDescription = stringResource(R.string.chat_remove_item, text),
                onRemove = { onChange(share.copy(text = "")) },
            )
        }
    }
}

@Composable
private fun SheetNote(text: String, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = color,
        maxLines = 3,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
    )
}

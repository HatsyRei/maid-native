package com.hatsyrei.maidnative.ui.chat

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hatsyrei.maidnative.R
import com.hatsyrei.maidnative.domain.PromptPreset
import com.hatsyrei.maidnative.domain.PromptPresets
import com.hatsyrei.maidnative.ui.common.AppDialog
import com.hatsyrei.maidnative.ui.icons.AddIcon
import com.hatsyrei.maidnative.ui.icons.SaveAltIcon

private sealed interface PromptStep {
    data object List : PromptStep

    /** [id] null saves a new preset; [title] tells "save current" from "new" apart. */
    data class Edit(val id: String?, val name: String, val text: String, @StringRes val title: Int) : PromptStep

    data class Delete(val preset: PromptPreset) : PromptStep

    data class Replace(val preset: PromptPreset) : PromptStep
}

/**
 * Saved system prompts: a sheet listing them, plus the edit, delete and
 * replace-confirmation dialogs it leads to. Shared by Settings (applying sets
 * the default for new chats) and a chat's system prompt card (applying sets
 * that chat's prompt), which differ only in [onApply] and [confirmApply].
 *
 * Edits and deletes return to the sheet; applying closes everything.
 */
@Composable
internal fun PromptPresetManager(
    presets: List<PromptPreset>,
    current: String,
    onApply: (PromptPreset) -> Unit,
    onSave: (id: String?, name: String, text: String) -> Unit,
    onDelete: (id: String) -> Unit,
    onDismiss: () -> Unit,
    /** Whether applying [PromptPreset] would discard something worth asking about first. */
    confirmApply: (PromptPreset) -> Boolean = { false },
) {
    var step by remember { mutableStateOf<PromptStep>(PromptStep.List) }
    val back = { step = PromptStep.List }
    val apply = { preset: PromptPreset ->
        onDismiss()
        onApply(preset)
    }

    when (val s = step) {
        PromptStep.List -> PromptPresetSheet(
            presets = presets,
            current = current,
            onSaveCurrent = {
                step = PromptStep.Edit(null, PromptPresets.suggestName(current), current, R.string.prompt_save_title)
            },
            onNew = { step = PromptStep.Edit(null, "", "", R.string.prompt_new) },
            onApply = { if (confirmApply(it)) step = PromptStep.Replace(it) else apply(it) },
            onEdit = { step = PromptStep.Edit(it.id, it.name, it.text, R.string.prompt_edit_title) },
            onDelete = { step = PromptStep.Delete(it) },
            onDismiss = onDismiss,
        )

        is PromptStep.Edit -> PromptPresetDialog(
            title = stringResource(s.title),
            initialName = s.name,
            initialText = s.text,
            takenNames = presets.filter { it.id != s.id }.map { it.name },
            onDismiss = back,
            onConfirm = { name, text ->
                onSave(s.id, name, text)
                back()
            },
        )

        is PromptStep.Delete -> ConfirmDialog(
            title = stringResource(R.string.preset_delete_title),
            message = stringResource(R.string.prompt_delete_message, s.preset.name),
            onDismiss = back,
            onConfirm = {
                onDelete(s.preset.id)
                back()
            },
        )

        is PromptStep.Replace -> AppDialog(
            onDismissRequest = back,
            title = { Text(stringResource(R.string.prompt_replace_title)) },
            text = { Text(stringResource(R.string.prompt_replace_message)) },
            confirmButton = {
                TextButton(onClick = { apply(s.preset) }) {
                    Text(stringResource(R.string.prompt_replace_confirm), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = back) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PromptPresetSheet(
    presets: List<PromptPreset>,
    current: String,
    onSaveCurrent: () -> Unit,
    onNew: () -> Unit,
    onApply: (PromptPreset) -> Unit,
    onEdit: (PromptPreset) -> Unit,
    onDelete: (PromptPreset) -> Unit,
    onDismiss: () -> Unit,
) {
    val active = current.trim()
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.navigationBarsPadding()) {
            Text(
                text = stringResource(R.string.prompt_presets_title),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 8.dp),
            )
            ListItem(
                headlineContent = { Text(stringResource(R.string.prompt_save_current)) },
                supportingContent = { Text(active, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                leadingContent = { Icon(SaveAltIcon, contentDescription = null) },
                colors = TransparentListItem(),
                modifier = Modifier.clickable(onClick = onSaveCurrent),
            )
            ListItem(
                headlineContent = { Text(stringResource(R.string.prompt_new)) },
                leadingContent = { Icon(AddIcon, contentDescription = null) },
                colors = TransparentListItem(),
                modifier = Modifier.clickable(onClick = onNew),
            )
            HorizontalDivider()
            if (presets.isEmpty()) {
                Text(
                    text = stringResource(R.string.prompt_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 16.dp),
                )
            } else {
                LazyColumn(modifier = Modifier.heightIn(max = 360.dp)) {
                    items(presets, key = { it.id }) { preset ->
                        PromptPresetRow(
                            preset = preset,
                            active = preset.text == active,
                            onApply = { onApply(preset) },
                            onEdit = { onEdit(preset) },
                            onDelete = { onDelete(preset) },
                        )
                    }
                }
            }
        }
    }
}

private val MenuItemPadding = PaddingValues(horizontal = 20.dp, vertical = 0.dp)

/** On top of the 12dp the menu item already puts between label and trailing icon. */
private val MenuIconGap = 8.dp

@Composable
private fun PromptPresetRow(
    preset: PromptPreset,
    active: Boolean,
    onApply: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    ListItem(
        headlineContent = {
            Text(
                text = preset.name,
                color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        supportingContent = { Text(preset.text, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        leadingContent = {
            if (active) {
                Icon(
                    Icons.Filled.Check,
                    contentDescription = stringResource(R.string.preset_in_use),
                    tint = MaterialTheme.colorScheme.primary,
                )
            } else {
                Spacer(Modifier.size(24.dp))
            }
        },
        trailingContent = {
            Box {
                IconButton(onClick = { menuOpen = true }) {
                    Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.preset_options))
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.action_edit)) },
                        trailingIcon = {
                            Icon(
                                Icons.Filled.Edit,
                                contentDescription = null,
                                modifier = Modifier.padding(start = MenuIconGap),
                            )
                        },
                        contentPadding = MenuItemPadding,
                        onClick = {
                            menuOpen = false
                            onEdit()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error) },
                        trailingIcon = {
                            Icon(
                                Icons.Filled.Delete,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.padding(start = MenuIconGap),
                            )
                        },
                        contentPadding = MenuItemPadding,
                        onClick = {
                            menuOpen = false
                            onDelete()
                        },
                    )
                }
            }
        },
        colors = TransparentListItem(),
        modifier = Modifier.clickable(onClick = onApply),
    )
}

/** Rows sit on the sheet's own container instead of repainting it with `surface`. */
@Composable
private fun TransparentListItem() = ListItemDefaults.colors(containerColor = Color.Transparent)

/** Name and prompt together, since a prompt is as likely to need editing as its name. */
@Composable
private fun PromptPresetDialog(
    title: String,
    initialName: String,
    initialText: String,
    takenNames: List<String>,
    onDismiss: () -> Unit,
    onConfirm: (name: String, text: String) -> Unit,
) {
    val name = rememberTextFieldState(initialName)
    val text = rememberTextFieldState(initialText)
    val trimmedName = name.text.toString().trim()
    val trimmedText = text.text.toString().trim()
    val replacesExisting = takenNames.any { it.equals(trimmedName, ignoreCase = true) }
    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                OutlinedTextField(
                    state = name,
                    label = { Text(stringResource(R.string.preset_name_label)) },
                    lineLimits = TextFieldLineLimits.SingleLine,
                    supportingText = if (replacesExisting) {
                        { Text(stringResource(R.string.preset_replaces_existing)) }
                    } else {
                        null
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    state = text,
                    label = { Text(stringResource(R.string.prompt_text_label)) },
                    lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 4, maxHeightInLines = 8),
                    // Just enough room for the floating label above the border.
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(trimmedName, trimmedText) },
                enabled = trimmedName.isNotEmpty() && trimmedText.isNotEmpty(),
            ) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

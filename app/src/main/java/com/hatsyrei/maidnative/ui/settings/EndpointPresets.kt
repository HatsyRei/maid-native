package com.hatsyrei.maidnative.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import com.hatsyrei.maidnative.R
import com.hatsyrei.maidnative.data.prefs.SettingsRepository.EndpointPreset
import com.hatsyrei.maidnative.ui.common.PresetRow
import com.hatsyrei.maidnative.ui.common.PresetSheet
import com.hatsyrei.maidnative.ui.common.SheetListItem
import com.hatsyrei.maidnative.ui.common.TextInputDialog

/**
 * The saved Base URL + API key pairs, as a bottom sheet: saving and loading share
 * one affordance, and the extra height over a dialog leaves room for each row's
 * rename/delete menu.
 */
@Composable
internal fun EndpointPresetSheet(
    presets: List<EndpointPreset>,
    activeBaseURL: String,
    activeApiKey: String,
    onSaveCurrent: () -> Unit,
    onApply: (EndpointPreset) -> Unit,
    onRename: (EndpointPreset) -> Unit,
    onDelete: (EndpointPreset) -> Unit,
    onDismiss: () -> Unit,
) {
    PresetSheet(
        title = stringResource(R.string.settings_saved_endpoints),
        emptyText = stringResource(R.string.preset_empty),
        presets = presets,
        key = { it.id },
        onDismiss = onDismiss,
        actions = {
            SheetListItem(
                onClick = onSaveCurrent,
                supportingContent = {
                    Text(activeBaseURL, maxLines = 1, overflow = TextOverflow.Ellipsis)
                },
                leadingContent = { Icon(Icons.Filled.Add, contentDescription = null) },
            ) {
                Text(stringResource(R.string.preset_save_current))
            }
        },
    ) { preset ->
        PresetRow(
            name = preset.name,
            active = preset.baseURL == activeBaseURL && preset.keyReadable && preset.apiKey == activeApiKey,
            editLabel = stringResource(R.string.action_rename),
            onApply = { onApply(preset) },
            onEdit = { onRename(preset) },
            onDelete = { onDelete(preset) },
        ) {
            Column {
                Text(preset.baseURL, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (preset.keyReadable) {
                    Text(
                        maskKey(preset.apiKey, stringResource(R.string.preset_no_api_key)),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else {
                    Text(
                        stringResource(R.string.preset_key_unreadable),
                        color = MaterialTheme.colorScheme.error,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
internal fun PresetNameDialog(
    title: String,
    confirmLabel: String,
    initial: String,
    takenNames: List<String>,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    val replacesExisting = stringResource(R.string.preset_replaces_existing)
    TextInputDialog(
        title = title,
        initial = initial,
        confirmLabel = confirmLabel,
        onDismiss = onDismiss,
        onConfirm = onConfirm,
        label = stringResource(R.string.preset_name_label),
        // Returns "" rather than nothing so the slot stays occupied, and the
        // warning appearing doesn't resize the dialog.
        supportingText = { name ->
            if (takenNames.any { it.equals(name, ignoreCase = true) }) {
                replacesExisting
            } else {
                ""
            }
        },
    )
}

/** Seeds the save dialog with the endpoint's host, which is the name most users would type anyway. */
internal fun defaultPresetName(baseURL: String): String =
    baseURL.substringAfter("://").substringBefore("/").substringBefore(":").ifBlank { "Endpoint" }

/** Never renders a key that could be read off the screen; short keys show no digits at all. */
private fun maskKey(key: String, noKey: String): String = when {
    key.isEmpty() -> noKey
    key.length <= 8 -> "••••"
    else -> "••••" + key.takeLast(4)
}

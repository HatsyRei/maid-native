package com.hatsyrei.maidnative.ui.common

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hatsyrei.maidnative.R

private val MenuItemPadding = PaddingValues(horizontal = 20.dp, vertical = 0.dp)

/** On top of the 12dp the menu item already puts between label and trailing icon. */
private val MenuIconGap = 8.dp

/**
 * A bottom sheet of saved presets: [title], the sheet's own [actions] rows (save
 * current, new), then [presets] as [row]s, or [emptyText] when there are none.
 * A sheet rather than a dialog, so each row has room for its options menu.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun <T> PresetSheet(
    title: String,
    emptyText: String,
    presets: List<T>,
    key: (T) -> Any,
    onDismiss: () -> Unit,
    actions: @Composable ColumnScope.() -> Unit,
    row: @Composable (T) -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.navigationBarsPadding()) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 8.dp),
            )
            actions()
            HorizontalDivider()
            if (presets.isEmpty()) {
                Text(
                    text = emptyText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 16.dp),
                )
            } else {
                LazyColumn(modifier = Modifier.heightIn(max = 360.dp)) {
                    items(presets, key = key) { row(it) }
                }
            }
        }
    }
}

/**
 * One saved preset: tapping applies it, a check marks the [active] one, and its
 * options menu offers [editLabel] (rename or edit) and delete.
 */
@Composable
internal fun PresetRow(
    name: String,
    active: Boolean,
    editLabel: String,
    onApply: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    supportingContent: @Composable () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    SheetListItem(
        onClick = onApply,
        supportingContent = supportingContent,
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
                        text = { Text(editLabel) },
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
    ) {
        Text(
            text = name,
            color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

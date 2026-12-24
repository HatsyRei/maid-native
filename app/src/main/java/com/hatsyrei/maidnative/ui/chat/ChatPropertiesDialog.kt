package com.hatsyrei.maidnative.ui.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.hatsyrei.maidnative.R
import com.hatsyrei.maidnative.domain.ChatStats
import com.hatsyrei.maidnative.domain.ContextLimit
import com.hatsyrei.maidnative.domain.tools.LinkedFile
import com.hatsyrei.maidnative.ui.common.AppDialog
import com.hatsyrei.maidnative.ui.common.TextInputDialog

/**
 * Statistics and linked files for one conversation.
 *
 * Takes an already-computed [ChatStats] rather than the tree: every parameter
 * is then stable, so while a reply streams behind the dialog this skips instead
 * of recomposing once per token. The caller owns the `remember` that keeps the
 * aggregation itself from re-running.
 */
@Composable
internal fun ChatPropertiesDialog(
    title: String,
    stats: ChatStats,
    contextSize: Int?,
    /** The active model's size from its endpoint's model settings, which stands in while [contextSize] is unset. */
    modelContextSize: Int?,
    files: List<LinkedFile>,
    grantedFiles: Set<String>?,
    onOpenFile: (LinkedFile) -> Unit,
    onUnlinkFile: (LinkedFile) -> Unit,
    onRelinkFile: (LinkedFile) -> Unit,
    onSetContextSize: (Int?) -> Unit,
    canCompact: Boolean,
    onCompact: () -> Unit,
    onDismiss: () -> Unit,
) {
    var editingSize by remember { mutableStateOf(false) }
    if (editingSize) {
        ContextSizeDialog(
            initial = contextSize,
            onDismiss = { editingSize = false },
            onConfirm = {
                onSetContextSize(it)
                editingSize = false
            },
        )
    }
    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, maxLines = 2) },
        text = {
            Column {
                StatRow(
                    stringResource(R.string.properties_conversation_size),
                    stats.conversationTokens.tokens(stats.sizeAccuracy),
                )
                StatRow(
                    stringResource(R.string.properties_context_size),
                    contextSize?.let { pluralStringResource(R.plurals.properties_tokens, it, it.formatted()) }
                        ?: modelContextSize?.let {
                            stringResource(
                                R.string.context_size_from_model,
                                pluralStringResource(R.plurals.properties_tokens, it, it.formatted()),
                            )
                        }
                        ?: stringResource(R.string.context_size_none),
                    onEdit = { editingSize = true },
                )
                StatRow(stringResource(R.string.properties_average_speed), stats.tokensPerSecond.tokensPerSecond())
                StatRow(stringResource(R.string.properties_average_response), stats.averageResponseMs.duration())
                StatRow(stringResource(R.string.properties_time_to_first_token), stats.averageTtftMs.duration())
                val notes = stats.notes()
                if (notes.isNotEmpty()) {
                    Column(
                        modifier = Modifier.padding(top = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        notes.forEach { Note(it) }
                    }
                }
                if (files.isNotEmpty()) {
                    Text(
                        text = stringResource(R.string.properties_linked_files),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 24.dp, bottom = 8.dp),
                    )
                    LinkedFileRows(
                        files = files,
                        granted = grantedFiles,
                        onOpen = onOpenFile,
                        onUnlink = onUnlinkFile,
                        onRelink = onRelinkFile,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) }
        },
        neutralButton = {
            TextButton(onClick = onCompact, enabled = canCompact) { Text(stringResource(R.string.chat_compact)) }
        },
    )
}

/** The context size a chat is meant to fit; blank clears it. */
@Composable
internal fun ContextSizeDialog(
    initial: Int?,
    onDismiss: () -> Unit,
    onConfirm: (Int?) -> Unit,
) {
    TextInputDialog(
        title = stringResource(R.string.properties_context_size),
        initial = initial?.toString().orEmpty(),
        confirmLabel = stringResource(R.string.action_save),
        onDismiss = onDismiss,
        onConfirm = { onConfirm(ContextLimit.parse(it)) },
        description = stringResource(R.string.context_size_description),
        placeholder = stringResource(R.string.context_size_none),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        valid = { it.isEmpty() || ContextLimit.parse(it) != null },
    )
}

/** [onEdit] makes the row a button, marked with a pencil. */
@Composable
private fun StatRow(label: String, value: String, onEdit: (() -> Unit)? = null) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onEdit != null) Modifier.clickable(onClick = onEdit) else Modifier)
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(end = 16.dp),
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.End,
            )
            if (onEdit != null) {
                Icon(
                    Icons.Filled.Edit,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .padding(start = 8.dp)
                        .size(16.dp),
                )
            }
        }
    }
}

@Composable
private fun Note(text: String) {
    Row {
        Text(
            text = "\u2022",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(end = 8.dp),
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Everything the figures above need qualified, in the order they appear. */
@Composable
private fun ChatStats.notes(): List<String> {
    val size = sizeNote()
    val partial = if (partialSample) {
        pluralStringResource(R.plurals.properties_partial_sample, assistantMessages, statsTurns, assistantMessages)
    } else {
        null
    }
    return listOfNotNull(size, partial)
}

@Composable
private fun ChatStats.sizeNote(): String? {
    if (conversationTokens == null) return null
    return when (sizeAccuracy) {
        ChatStats.SizeAccuracy.EXACT -> null
        ChatStats.SizeAccuracy.AT_LEAST -> stringResource(R.string.properties_size_grown)
        ChatStats.SizeAccuracy.AT_MOST -> stringResource(R.string.properties_size_shrunk)
    }
}

@Composable
private fun Int?.tokens(accuracy: ChatStats.SizeAccuracy): String {
    if (this == null) return UNKNOWN
    val count = pluralStringResource(R.plurals.properties_tokens, this, formatted())
    return when (accuracy) {
        ChatStats.SizeAccuracy.AT_LEAST -> stringResource(R.string.properties_at_least, count)
        ChatStats.SizeAccuracy.AT_MOST -> stringResource(R.string.properties_at_most, count)
        else -> count
    }
}

private fun Double?.tokensPerSecond(): String =
    if (this == null) UNKNOWN else formatTokensPerSecond(this)


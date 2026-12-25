package com.hatsyrei.maidnative.ui.common

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hatsyrei.maidnative.R

/**
 * One-field confirm dialog: rename, system prompt, preset name.
 *
 * The caret is seeded at the end so editing an existing value starts where the
 * user would continue typing rather than before it. [supportingText] is called
 * with the trimmed text and may return an empty string to hold the slot open,
 * which keeps a conditional warning from resizing the dialog as it appears.
 */
@Composable
internal fun TextInputDialog(
    title: String,
    initial: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
    description: String? = null,
    label: String? = null,
    multiline: Boolean = false,
    supportingText: ((String) -> String)? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    /** Whether the trimmed text may be confirmed; by default, anything but blank. */
    valid: (String) -> Boolean = { it.isNotEmpty() },
    placeholder: String? = null,
    /** A secondary action such as Remove, at the start of the button row. */
    neutralButton: (@Composable () -> Unit)? = null,
    /** What is being edited, such as a model id, in a single monospace line right above the field. */
    subject: String? = null,
) {
    val text = rememberTextFieldState(initial)
    val trimmed = text.text.toString().trim()
    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                if (description != null) {
                    Text(
                        text = description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (subject != null) {
                    Text(
                        text = subject,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.MiddleEllipsis,
                        modifier = Modifier.padding(top = if (description != null) 12.dp else 0.dp),
                    )
                }
                OutlinedTextField(
                    state = text,
                    label = label?.let { { Text(it) } },
                    placeholder = placeholder?.let { { Text(it) } },
                    keyboardOptions = keyboardOptions,
                    lineLimits = if (multiline) {
                        TextFieldLineLimits.MultiLine(minHeightInLines = 4, maxHeightInLines = 8)
                    } else {
                        TextFieldLineLimits.SingleLine
                    },
                    supportingText = supportingText?.let {
                        { Text(text = it(trimmed), modifier = Modifier.padding(top = 6.dp)) }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            top = when {
                                subject != null -> 8.dp
                                description != null -> 12.dp
                                else -> 0.dp
                            },
                        ),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(trimmed) }, enabled = valid(trimmed)) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
        neutralButton = neutralButton,
    )
}

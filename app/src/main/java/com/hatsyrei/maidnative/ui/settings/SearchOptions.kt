package com.hatsyrei.maidnative.ui.settings

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hatsyrei.maidnative.R
import com.hatsyrei.maidnative.domain.tools.SearchEngine
import com.hatsyrei.maidnative.domain.tools.WebSearch
import com.hatsyrei.maidnative.ui.chat.ConfirmDialog
import com.hatsyrei.maidnative.ui.common.AppDialog
import com.hatsyrei.maidnative.ui.icons.AddIcon

/**
 * The saved search engines, as the MCP server list works: adding, editing and
 * deleting one is written at once, while which one is used is a draft for Save.
 */
@Composable
internal fun SearchEnginesDialog(
    engines: List<SearchEngine>,
    active: String,
    allowCleartext: Boolean,
    onSave: (engines: List<SearchEngine>, active: String) -> Unit,
    onDismiss: () -> Unit,
) {
    // Held here rather than read back from [engines], which lags each write by a store round trip.
    var saved by remember { mutableStateOf(engines) }
    var savedActive by remember { mutableStateOf(WebSearch.active(engines, active)?.id.orEmpty()) }
    var selected by remember { mutableStateOf(savedActive) }
    // An engine not yet in [saved] is being added.
    var editing by remember { mutableStateOf<SearchEngine?>(null) }
    var deleting by remember { mutableStateOf(false) }

    // A deleted active engine hands over to the first one left, as requests would.
    fun write(next: List<SearchEngine>) {
        saved = next
        savedActive = WebSearch.active(next, savedActive)?.id.orEmpty()
        selected = WebSearch.active(next, selected)?.id.orEmpty()
        onSave(next, savedActive)
    }

    editing?.let { engine ->
        SearchEngineDialog(
            engine = engine,
            isNew = saved.none { it.id == engine.id },
            allowCleartext = allowCleartext,
            onDismiss = { editing = null },
            onDelete = { deleting = true },
            onConfirm = { edited ->
                write(
                    if (saved.any { it.id == edited.id }) {
                        saved.map { if (it.id == edited.id) edited else it }
                    } else {
                        saved + edited
                    },
                )
                editing = null
            },
        )
        // Over the editor, so backing out of it keeps what was typed.
        if (deleting) {
            ConfirmDialog(
                title = stringResource(R.string.search_delete_engine),
                message = stringResource(R.string.search_delete_message, engine.name),
                onDismiss = { deleting = false },
                onConfirm = {
                    write(saved.filterNot { it.id == engine.id })
                    deleting = false
                    editing = null
                },
            )
        }
        return
    }

    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.search_engines)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                DialogNote(stringResource(R.string.search_disclosure), Modifier.padding(bottom = 8.dp))
                saved.forEach { engine ->
                    EngineRow(
                        engine = engine,
                        blocked = engine.cleartext && !allowCleartext,
                        selected = engine.id == selected,
                        onSelect = { selected = engine.id },
                        onEdit = { editing = engine },
                    )
                }
                TextButton(
                    onClick = { editing = SearchEngine(name = "", url = "") },
                    contentPadding = ButtonDefaults.TextButtonWithIconContentPadding,
                ) {
                    Icon(AddIcon, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                    Text(
                        stringResource(R.string.search_add_engine),
                        modifier = Modifier.padding(start = ButtonDefaults.IconSpacing),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (selected != savedActive) onSave(saved, selected)
                    onDismiss()
                },
            ) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

@Composable
private fun DialogNote(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier = modifier,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun EngineRow(
    engine: SearchEngine,
    blocked: Boolean,
    selected: Boolean,
    onSelect: () -> Unit,
    onEdit: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                engine.name,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                if (blocked) stringResource(R.string.mcp_url_cleartext_blocked) else engine.url,
                style = MaterialTheme.typography.bodySmall,
                color = if (blocked) colors.error else colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick = onEdit) {
            Icon(Icons.Filled.Edit, contentDescription = stringResource(R.string.action_edit))
        }
    }
}

@Composable
private fun SearchEngineDialog(
    engine: SearchEngine,
    isNew: Boolean,
    allowCleartext: Boolean,
    onDismiss: () -> Unit,
    onDelete: () -> Unit,
    onConfirm: (SearchEngine) -> Unit,
) {
    val name = rememberTextFieldState(engine.name)
    val url = rememberTextFieldState(engine.url)
    val newUrl = url.text.toString().trim()
    val parsed = WebSearch.url(newUrl, "x")
    // A blank name falls back to the engine's host, which is usually what one would type.
    val newName = name.text.toString().trim().ifEmpty { parsed?.host.orEmpty() }
    val invalid = newUrl.isNotEmpty() && parsed == null
    val blocked = parsed != null && !parsed.isHttps && !allowCleartext
    val colors = MaterialTheme.colorScheme

    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (isNew) R.string.search_add_title else R.string.search_edit_title)) },
        text = {
            // The dialog's own window; the caller's focus manager can't clear focus in here.
            val focusManager = LocalFocusManager.current
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                // A tap on empty space drops focus, as in Settings. Runs after any child handles the tap.
                modifier = Modifier.pointerInput(Unit) { detectTapGestures { focusManager.clearFocus() } },
            ) {
                DialogNote(stringResource(R.string.search_empty))
                OutlinedTextField(
                    state = name,
                    label = { Text(stringResource(R.string.mcp_name)) },
                    placeholder = parsed?.host?.let { host -> { Text(host) } },
                    lineLimits = TextFieldLineLimits.SingleLine,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    state = url,
                    label = { Text(stringResource(R.string.search_url)) },
                    placeholder = { Text("https://…?q=${WebSearch.PLACEHOLDER}", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    lineLimits = TextFieldLineLimits.SingleLine,
                    isError = invalid || blocked,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Uri,
                        autoCorrectEnabled = false,
                        capitalization = KeyboardCapitalization.None,
                        imeAction = ImeAction.Done,
                    ),
                    onKeyboardAction = { focusManager.clearFocus() },
                    supportingText = {
                        Text(
                            stringResource(
                                when {
                                    invalid -> R.string.search_url_invalid
                                    blocked -> R.string.mcp_url_cleartext_blocked
                                    else -> R.string.search_url_hint
                                },
                            ),
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(engine.copy(name = newName, url = newUrl)) },
                // Plain HTTP while that is off still saves, as an MCP server does; requests leave it out.
                enabled = parsed != null && newName.isNotEmpty(),
            ) {
                Text(stringResource(R.string.action_save))
            }
        },
        neutralButton = if (isNew) {
            null
        } else {
            { TextButton(onClick = onDelete) { Text(stringResource(R.string.action_delete), color = colors.error) } }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

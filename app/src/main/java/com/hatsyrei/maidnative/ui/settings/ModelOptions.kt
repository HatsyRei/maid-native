package com.hatsyrei.maidnative.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.hatsyrei.maidnative.R
import com.hatsyrei.maidnative.domain.Thinking
import com.hatsyrei.maidnative.ui.common.AppDialog
import com.hatsyrei.maidnative.ui.icons.AddIcon
import com.hatsyrei.maidnative.ui.icons.CloseIcon
import kotlin.math.roundToInt

/**
 * Thinking as a sampling-style override: the row turns it off, and while it is
 * on the slider steps from Auto (no effort sent, the endpoint decides) through
 * the user's levels in order. The Advanced chip below edits those levels.
 */
@Composable
internal fun ThinkingRow(
    thinking: Thinking,
    levels: List<String>,
    replayReasoning: Boolean,
    onSelect: (Thinking) -> Unit,
    onAdvanced: () -> Unit,
) {
    // Stop 0 is Auto; stop i is levels[i - 1]. Held locally so the thumb doesn't
    // wait on the DataStore round trip while it is dragged.
    var stop by remember(thinking, levels) {
        mutableIntStateOf(thinking.effort?.let { levels.indexOf(it) + 1 } ?: 0)
    }
    // Where turning thinking back on resumes, as the sampling rows do.
    var parked by remember { mutableStateOf(thinking.effort) }
    val auto = stringResource(R.string.sampling_auto)

    OverrideRow(
        title = stringResource(R.string.settings_thinking),
        summary = stringResource(R.string.settings_thinking_summary),
        enabled = thinking.enabled,
        pill = if (thinking.enabled) thinking.effort ?: auto else stringResource(R.string.thinking_off),
        onToggle = { on -> onSelect(if (on) Thinking(effort = parked?.takeIf { it in levels }) else Thinking.OFF) },
    ) {
        Column {
            if (levels.isNotEmpty()) {
                SlimSlider(
                    value = stop.toFloat(),
                    onValueChange = {
                        val next = it.roundToInt().coerceIn(0, levels.size)
                        if (next != stop) {
                            stop = next
                            parked = levels.getOrNull(next - 1)
                            onSelect(Thinking(effort = parked))
                        }
                    },
                    valueRange = 0f..levels.size.toFloat(),
                    steps = levels.size - 1,
                )
            }
            AdvancedChip(active = levels != Thinking.DEFAULT_LEVELS || replayReasoning, onClick = onAdvanced)
        }
    }
}

/** Opens the thinking options; filled while they differ from the defaults, like the sampling chips. */
@Composable
private fun AdvancedChip(active: Boolean, onClick: () -> Unit) {
    AssistChip(
        onClick = onClick,
        label = { Text(stringResource(R.string.advanced_title)) },
        // The Tools chip's wrench, run the same size down.
        leadingIcon = { Icon(Icons.Filled.Build, contentDescription = null, modifier = Modifier.size(16.dp)) },
        colors = if (!active) {
            AssistChipDefaults.assistChipColors()
        } else {
            AssistChipDefaults.assistChipColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                leadingIconContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        border = if (active) null else AssistChipDefaults.assistChipBorder(enabled = true),
    )
}

private class LevelDraft(val id: Int, text: String, val focusOnAdd: Boolean = false) {
    val state = TextFieldState(text)
    val text: String get() = state.text.toString()
}

/** SingleLine only hides pasted line breaks on screen; drop them from the text itself. */
private val StripNewlines = InputTransformation {
    val text = asCharSequence()
    for (i in text.length - 1 downTo 0) {
        if (text[i] == '\n' || text[i] == '\r') replace(i, i + 1, "")
    }
}

/**
 * The thinking levels as editable pills, in slider order; each is sent as
 * `reasoning_effort` exactly as typed. Blank and repeated pills are dropped on
 * save. The pills scroll within a capped height rather than growing the dialog.
 * Below them, whether past thinking is sent back.
 */
@Composable
internal fun AdvancedDialog(
    levels: List<String>,
    replayReasoning: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (levels: List<String>, replayReasoning: Boolean) -> Unit,
) {
    var nextId by remember { mutableIntStateOf(levels.size) }
    val drafts = remember { mutableStateListOf(*levels.mapIndexed { i, level -> LevelDraft(i, level) }.toTypedArray()) }
    var replay by remember { mutableStateOf(replayReasoning) }

    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.advanced_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
                Text(
                    stringResource(R.string.thinking_levels_help),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                // Capped so a long list scrolls in place instead of growing the dialog.
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 240.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    drafts.forEach { draft ->
                        key(draft.id) {
                            LevelPill(draft, onRemove = { drafts.remove(draft) })
                        }
                    }
                    AddPill(onClick = { drafts += LevelDraft(nextId++, "", focusOnAdd = true) })
                }
                SwitchRow(
                    title = stringResource(R.string.thinking_replay),
                    summary = stringResource(R.string.thinking_replay_summary),
                    checked = replay,
                    onCheckedChange = { replay = it },
                )
            }
        },
        neutralButton = {
            TextButton(onClick = {
                drafts.clear()
                Thinking.DEFAULT_LEVELS.forEach { drafts += LevelDraft(nextId++, it) }
            }) { Text(stringResource(R.string.thinking_reset_levels)) }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(Thinking.clean(drafts.map { it.text }), replay) }) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

/** A pill whose text is edited in place and that wraps it as typed; the cross removes it. */
@Composable
private fun LevelPill(draft: LevelDraft, onRemove: () -> Unit) {
    val focus = remember { FocusRequester() }
    // The dialog's own window; the caller's focus manager can't clear focus in here.
    val focusManager = LocalFocusManager.current
    LaunchedEffect(Unit) { if (draft.focusOnAdd) focus.requestFocus() }
    val colors = MaterialTheme.colorScheme
    Surface(shape = CircleShape, color = colors.primaryContainer, contentColor = colors.onPrimaryContainer) {
        Row(
            modifier = Modifier
                .height(PILL_HEIGHT)
                .padding(start = 14.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicTextField(
                state = draft.state,
                inputTransformation = StripNewlines,
                lineLimits = TextFieldLineLimits.SingleLine,
                textStyle = MaterialTheme.typography.labelLarge.copy(color = colors.onPrimaryContainer),
                cursorBrush = SolidColor(colors.primary),
                keyboardOptions = KeyboardOptions(
                    autoCorrectEnabled = false,
                    capitalization = KeyboardCapitalization.None,
                    imeAction = ImeAction.Done,
                ),
                onKeyboardAction = { focusManager.clearFocus() },
                modifier = Modifier
                    .focusRequester(focus)
                    .width(IntrinsicSize.Min)
                    .widthIn(min = 24.dp, max = 200.dp),
            )
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onRemove),
            ) {
                Icon(
                    CloseIcon,
                    contentDescription = stringResource(R.string.thinking_remove_level),
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

@Composable
private fun AddPill(onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    // Not Surface(onClick): that pads the pill out to a 48dp touch target, which
    // sits it lower than the 36dp level pills beside it.
    Surface(
        modifier = Modifier
            .clip(CircleShape)
            .clickable(onClick = onClick),
        shape = CircleShape,
        color = Color.Transparent,
        contentColor = colors.onSurfaceVariant,
        border = BorderStroke(1.dp, colors.outlineVariant),
    ) {
        Row(
            modifier = Modifier
                .height(PILL_HEIGHT)
                .padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(AddIcon, contentDescription = null, modifier = Modifier.size(16.dp))
            Text(stringResource(R.string.thinking_add_level), style = MaterialTheme.typography.labelLarge)
        }
    }
}

/** Shared by the level and add pills, so a row of them lines up whatever each holds. */
private val PILL_HEIGHT = 36.dp

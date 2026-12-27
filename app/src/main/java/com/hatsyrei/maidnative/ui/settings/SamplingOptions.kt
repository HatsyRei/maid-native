package com.hatsyrei.maidnative.ui.settings

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.maxLengthReject
import androidx.compose.foundation.text.input.then
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hatsyrei.maidnative.R
import com.hatsyrei.maidnative.domain.Sampling
import com.hatsyrei.maidnative.domain.SamplingParam
import com.hatsyrei.maidnative.ui.common.AppDialog
import com.hatsyrei.maidnative.ui.icons.CloseIcon
import com.hatsyrei.maidnative.ui.icons.RepeatIcon
import com.hatsyrei.maidnative.ui.icons.TuneIcon
import kotlinx.coroutines.flow.drop

internal enum class SamplingGroup(
    @StringRes val title: Int,
    val icon: ImageVector,
    val params: List<SamplingParam>,
) {
    SAMPLING(
        R.string.sampling_group_sampling,
        TuneIcon,
        listOf(SamplingParam.TEMPERATURE, SamplingParam.TOP_P, SamplingParam.TOP_K, SamplingParam.MIN_P),
    ),
    PENALTIES(
        R.string.sampling_group_penalty,
        RepeatIcon,
        listOf(SamplingParam.FREQUENCY_PENALTY, SamplingParam.PRESENCE_PENALTY),
    ),
}

/** Opens [group]'s dialog, and carries how many of its fields are currently overridden. */
@Composable
internal fun SamplingChip(group: SamplingGroup, sampling: Sampling, onClick: () -> Unit) {
    val overrides = group.params.count { sampling[it] != null }
    val active = overrides > 0
    val title = stringResource(group.title)
    AssistChip(
        onClick = onClick,
        label = { Text(if (active) stringResource(R.string.sampling_chip_count, title, overrides) else title) },
        leadingIcon = { Icon(group.icon, contentDescription = null) },
        // Filled when something is overridden, so the screen says at a glance
        // whether requests carry anything beyond the endpoint's own settings.
        // Same fill as the model pill and the selected chat entry.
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

/**
 * Per-field sampling overrides. Each row is off by default: an off field is left
 * out of the request entirely, so the endpoint's own flags — and the recommended
 * sampling llama.cpp reads from the model's metadata — still apply.
 */
@Composable
internal fun SamplingDialog(
    group: SamplingGroup,
    sampling: Sampling,
    onDismiss: () -> Unit,
    onConfirm: (Sampling) -> Unit,
) {
    var draft by remember { mutableStateOf(sampling) }

    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(group.title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                group.params.forEach { param ->
                    SamplingRow(param, draft[param]) { draft = draft.with(param, it) }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(draft) }) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

/** [value] null means the field is not overridden; [onChange] null turns it back off. */
@Composable
private fun SamplingRow(
    param: SamplingParam,
    value: Float?,
    onChange: (Float?) -> Unit,
) {
    val enabled = value != null
    // Holds the position while the row is off, so turning it back on resumes
    // where the user left it rather than snapping to the fallback.
    var parked by remember { mutableFloatStateOf(value ?: param.fallback) }
    val current = value ?: parked

    OverrideRow(
        title = stringResource(samplingLabel(param)),
        summary = stringResource(samplingSummary(param)),
        enabled = enabled,
        pill = if (enabled) param.format(current) else stringResource(R.string.sampling_auto),
        onToggle = { on -> onChange(if (on) parked else null) },
    ) {
        SlimSlider(
            value = current,
            onValueChange = {
                parked = it
                onChange(it)
            },
            valueRange = param.min..param.max,
        )
    }
}

/**
 * A setting that is off until the user takes it over: tapping the row toggles
 * it, [pill] says what applies, and [content] (a slider, usually) shows only
 * while it is on. With an [editor], that stands in for the pill while it is on.
 */
@Composable
internal fun OverrideRow(
    title: String,
    summary: String,
    enabled: Boolean,
    pill: String,
    onToggle: (Boolean) -> Unit,
    summaryLines: Int = 1,
    editor: (@Composable () -> Unit)? = null,
    content: (@Composable () -> Unit)? = null,
) {
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .toggleable(value = enabled, role = Role.Switch, onValueChange = onToggle),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge)
                Text(
                    summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = summaryLines,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (enabled && editor != null) editor() else ValuePill(text = pill, active = enabled)
        }

        if (content != null) {
            AnimatedVisibility(
                visible = enabled,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut(),
            ) {
                content()
            }
        }
    }
}

@StringRes
private fun samplingLabel(param: SamplingParam): Int = when (param) {
    SamplingParam.TEMPERATURE -> R.string.sampling_temperature
    SamplingParam.TOP_P -> R.string.sampling_top_p
    SamplingParam.TOP_K -> R.string.sampling_top_k
    SamplingParam.MIN_P -> R.string.sampling_min_p
    SamplingParam.FREQUENCY_PENALTY -> R.string.sampling_frequency_penalty
    SamplingParam.PRESENCE_PENALTY -> R.string.sampling_presence_penalty
}

/** Kept short enough to fit one line beside the value pill. */
@StringRes
private fun samplingSummary(param: SamplingParam): Int = when (param) {
    SamplingParam.TEMPERATURE -> R.string.sampling_temperature_summary
    SamplingParam.TOP_P -> R.string.sampling_top_p_summary
    SamplingParam.TOP_K -> R.string.sampling_top_k_summary
    SamplingParam.MIN_P -> R.string.sampling_min_p_summary
    SamplingParam.FREQUENCY_PENALTY -> R.string.sampling_frequency_penalty_summary
    SamplingParam.PRESENCE_PENALTY -> R.string.sampling_presence_penalty_summary
}

/** "Auto" in an outline while the endpoint decides; the user's value, filled, once overridden. */
@Composable
private fun ValuePill(text: String, active: Boolean) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = CircleShape,
        color = if (active) colors.primaryContainer else Color.Transparent,
        contentColor = if (active) colors.onPrimaryContainer else colors.onSurfaceVariant,
        border = if (active) null else BorderStroke(1.dp, colors.outlineVariant),
    ) {
        Row(
            modifier = Modifier
                .widthIn(min = 72.dp)
                .padding(start = 12.dp, end = if (active) 8.dp else 12.dp, top = 6.dp, bottom = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(text, style = MaterialTheme.typography.labelLarge)
            if (active) {
                Icon(CloseIcon, contentDescription = null, modifier = Modifier.size(16.dp))
            }
        }
    }
}

/**
 * [ValuePill] as a number field: the digits edit in place and the cross calls
 * [onClear]. Each number above zero is reported as it is typed, so leaving the
 * page mid-edit loses nothing; left empty or at zero, it clears. Its touch
 * area is taller than the pill, as a near miss would land on the row and
 * switch the setting off.
 */
@Composable
internal fun NumberPill(
    initial: Int,
    label: String,
    /** Takes focus with everything selected as it appears, ready to be typed over. */
    autoFocus: Boolean,
    onChange: (Int) -> Unit,
    onClear: () -> Unit,
    onFocus: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val style = MaterialTheme.typography.labelLarge
    val focusManager = LocalFocusManager.current
    val state = remember { TextFieldState(initial.toString()) }
    val currentOnChange by rememberUpdatedState(onChange)
    LaunchedEffect(state) {
        snapshotFlow { state.text.toString() }.drop(1).collect { text ->
            text.toIntOrNull()?.takeIf { it > 0 }?.let { currentOnChange(it) }
        }
    }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        if (autoFocus) {
            focus.requestFocus()
            state.edit { selection = TextRange(0, length) }
        }
    }
    var focused by remember { mutableStateOf(false) }

    val density = LocalDensity.current
    val pillHeight = with(density) { style.lineHeight.toDp() } + 12.dp
    val touchHeight = maxOf(pillHeight, 48.dp)
    // Sized by digit count, so the pill grows as it is typed in.
    val fieldWidth = with(density) { (state.text.length.coerceAtLeast(3) * DIGIT_WIDTH_SP).sp.toDp() }
    Box(modifier.keepAboveKeyboard(focused)) {
        Box(
            Modifier
                .matchParentSize()
                .padding(vertical = (touchHeight - pillHeight) / 2)
                .background(colors.primaryContainer, CircleShape),
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            BasicTextField(
                state = state,
                inputTransformation = InputTransformation.maxLengthReject(NUMBER_PILL_DIGITS).then {
                    if (!asCharSequence().all { it.isDigit() }) revertAllChanges()
                },
                lineLimits = TextFieldLineLimits.SingleLine,
                textStyle = style.copy(color = colors.onPrimaryContainer, textAlign = TextAlign.Center),
                cursorBrush = SolidColor(colors.onPrimaryContainer),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                onKeyboardAction = { focusManager.clearFocus() },
                decorator = { field ->
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .height(touchHeight)
                            .padding(start = 12.dp, end = 4.dp)
                            .width(fieldWidth),
                    ) { field() }
                },
                modifier = Modifier
                    .focusRequester(focus)
                    .onFocusChanged {
                        if (focused && !it.isFocused) {
                            val number = state.text.toString().toIntOrNull() ?: 0
                            if (number > 0) state.replaceText(number.toString()) else onClear()
                        }
                        if (focused != it.isFocused) onFocus(it.isFocused)
                        focused = it.isFocused
                    }
                    .semantics { contentDescription = label },
            )
            Box(
                contentAlignment = Alignment.CenterStart,
                modifier = Modifier
                    .size(width = 24.dp, height = touchHeight)
                    .clickable(interactionSource = null, indication = null) {
                        focusManager.clearFocus()
                        onClear()
                    }
                    // The row is already a switch that does the same.
                    .clearAndSetSemantics { },
            ) {
                Icon(
                    CloseIcon,
                    contentDescription = null,
                    tint = colors.onPrimaryContainer,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

/** Room for one digit of `labelLarge`, with some to spare. */
private const val DIGIT_WIDTH_SP = 9

/** Any number this long fits an Int. */
private const val NUMBER_PILL_DIGITS = 6

/** A thin track and round thumb, in place of M3's tall bar thumb and gapped track. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SlimSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    modifier: Modifier = Modifier,
    steps: Int = 0,
) {
    val colors = SliderDefaults.colors(inactiveTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest)
    // Material3 1.5 keeps thumb/track slots only on the SliderState overload.
    val state = remember(steps, valueRange) { SliderState(value, steps, valueRange) }
    SideEffect { state.value = value }
    Slider(
        state = state,
        onValueChange = onValueChange,
        modifier = modifier,
        colors = colors,
        thumb = {
            Box(
                Modifier
                    .size(20.dp)
                    .background(MaterialTheme.colorScheme.primary, CircleShape),
            )
        },
        track = { state ->
            SliderDefaults.Track(
                sliderState = state,
                colors = colors,
                thumbTrackGapSize = 0.dp,
                drawStopIndicator = null,
                modifier = Modifier.height(4.dp),
            )
        },
    )
}

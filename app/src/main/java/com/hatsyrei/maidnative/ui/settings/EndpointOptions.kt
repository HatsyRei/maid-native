package com.hatsyrei.maidnative.ui.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.hatsyrei.maidnative.R
import com.hatsyrei.maidnative.data.remote.Retry
import com.hatsyrei.maidnative.ui.common.AppDialog
import com.hatsyrei.maidnative.ui.icons.ReplayIcon
import java.text.DecimalFormat
import kotlin.math.abs
import kotlin.math.roundToInt

/** Lets plain-HTTP endpoints, MCP servers and search engines be contacted. */
@Composable
internal fun AllowHttpChip(allowed: Boolean, onToggle: (Boolean) -> Unit) {
    val colors = MaterialTheme.colorScheme
    FilterChip(
        selected = allowed,
        onClick = { onToggle(!allowed) },
        label = { Text(stringResource(R.string.settings_allow_http_chip)) },
        leadingIcon = if (allowed) {
            { Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(18.dp)) }
        } else {
            null
        },
        // The same fill as the other chips in Settings once switched on.
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = colors.surfaceVariant,
            selectedLabelColor = colors.onSurfaceVariant,
            selectedLeadingIconColor = colors.onSurfaceVariant,
        ),
    )
}

/** Opens the retry dialog; filled with the count while retrying is on, like the sampling chips. */
@Composable
internal fun RetryChip(policy: Retry.Policy, onClick: () -> Unit) {
    val active = policy.retries > 0
    val title = stringResource(R.string.retry_title)
    AssistChip(
        onClick = onClick,
        label = { Text(if (active) stringResource(R.string.sampling_chip_count, title, policy.retries) else title) },
        leadingIcon = { Icon(ReplayIcon, contentDescription = null) },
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
 * Retry settings as sampling-style overrides: the count turns retrying on, and
 * the waits keep their defaults (shown outlined) until taken over.
 */
@Composable
internal fun RetryDialog(policy: Retry.Policy, onDismiss: () -> Unit, onConfirm: (Retry.Policy) -> Unit) {
    var draft by remember { mutableStateOf(policy) }
    // Positions held while a row is off, so turning it back on resumes them.
    var parkedRetries by remember { mutableIntStateOf(policy.retries.takeIf { it > 0 } ?: DEFAULT_RETRIES) }
    var parkedFirst by remember { mutableLongStateOf(policy.firstWait) }
    var parkedMax by remember { mutableLongStateOf(policy.maxWait) }
    val on = draft.retries > 0

    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.retry_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                OverrideRow(
                    title = stringResource(R.string.retry_count),
                    summary = stringResource(R.string.retry_count_summary),
                    enabled = on,
                    pill = if (on) draft.retries.toString() else stringResource(R.string.retry_off),
                    onToggle = { draft = draft.copy(retries = if (it) parkedRetries else 0) },
                ) {
                    SlimSlider(
                        value = draft.retries.coerceAtLeast(1).toFloat(),
                        onValueChange = {
                            val next = it.roundToInt()
                            parkedRetries = next
                            draft = draft.copy(retries = next)
                        },
                        valueRange = 1f..Retry.MAX.toFloat(),
                        steps = Retry.MAX - 2,
                    )
                }

                AnimatedVisibility(
                    visible = on,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut(),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        WaitRow(
                            title = stringResource(R.string.retry_first_wait),
                            summary = stringResource(
                                if (draft.fixed) R.string.retry_first_wait_fixed_summary else R.string.retry_first_wait_summary,
                            ),
                            value = draft.firstWaitMs,
                            fallback = Retry.DEFAULT_FIRST_WAIT_MS,
                            stops = Retry.FIRST_WAITS,
                            parked = parkedFirst,
                            onChange = { ms ->
                                if (ms != null) parkedFirst = ms
                                draft = draft.copy(firstWaitMs = ms)
                            },
                        )
                        OverrideRow(
                            title = stringResource(R.string.retry_fixed),
                            summary = stringResource(R.string.retry_fixed_summary),
                            enabled = draft.fixed,
                            pill = stringResource(if (draft.fixed) R.string.retry_on else R.string.retry_off),
                            onToggle = { draft = draft.copy(fixed = it) },
                        )
                        AnimatedVisibility(
                            visible = !draft.fixed,
                            enter = expandVertically() + fadeIn(),
                            exit = shrinkVertically() + fadeOut(),
                        ) {
                            WaitRow(
                                title = stringResource(R.string.retry_max_wait),
                                summary = stringResource(R.string.retry_max_wait_summary),
                                value = draft.maxWaitMs,
                                fallback = Retry.DEFAULT_MAX_WAIT_MS,
                                stops = Retry.MAX_WAITS,
                                parked = parkedMax,
                                onChange = { ms ->
                                    if (ms != null) parkedMax = ms
                                    draft = draft.copy(maxWaitMs = ms)
                                },
                            )
                        }
                    }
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

/** [value] null keeps [fallback]; the slider steps through [stops] rather than a linear range. */
@Composable
private fun WaitRow(
    title: String,
    summary: String,
    value: Long?,
    fallback: Long,
    stops: List<Long>,
    parked: Long,
    onChange: (Long?) -> Unit,
) {
    val current = value ?: parked
    OverrideRow(
        title = title,
        summary = summary,
        enabled = value != null,
        pill = seconds(value ?: fallback),
        onToggle = { onChange(if (it) parked else null) },
    ) {
        SlimSlider(
            value = stops.indices.minBy { abs(stops[it] - current) }.toFloat(),
            onValueChange = { onChange(stops[it.roundToInt().coerceIn(stops.indices)]) },
            valueRange = 0f..stops.lastIndex.toFloat(),
            steps = stops.size - 2,
        )
    }
}

@Composable
private fun seconds(ms: Long): String =
    stringResource(R.string.retry_seconds, DecimalFormat("0.##").format(ms / 1000.0))

/** What turning retries on starts from; the original app's fixed count. */
private const val DEFAULT_RETRIES = 3

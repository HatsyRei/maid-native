package com.hatsyrei.maidnative.ui.settings

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.hatsyrei.maidnative.R
import com.hatsyrei.maidnative.domain.Thinking
import com.hatsyrei.maidnative.ui.common.AppDialog
import com.hatsyrei.maidnative.ui.icons.AddIcon
import com.hatsyrei.maidnative.ui.icons.CloseIcon
import com.hatsyrei.maidnative.ui.icons.DragIndicatorIcon
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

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

internal class LevelDraft(val id: Int, text: String, val focusOnAdd: Boolean = false) {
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
 * Dragging a level by its handle. The list keeps its order until the drop: the
 * held row follows the finger and the rows it passes slide a [step] aside. The
 * drop then moves the draft and clears every slide in the same frame, leaving
 * only the held row's distance from its new slot to settle, so nothing jumps.
 */
@Stable
internal class LevelReorder(
    private val drafts: SnapshotStateList<LevelDraft>,
    private val scroll: ScrollState,
    private val scope: CoroutineScope,
) {
    /** Row pitch in px: a row plus the gap below it. Rows are single-line, so all alike. */
    var step = 0f
    var viewport = 0f
    var held by mutableStateOf<Int?>(null)
        private set
    private var from = 0
    private var offset by mutableFloatStateOf(0f)
    private val slides = mutableStateMapOf<Int, Float>()
    private val targets = HashMap<Int, Float>()
    private val jobs = HashMap<Int, Job>()

    fun translation(id: Int): Float = if (id == held) offset else slides[id] ?: 0f

    fun start(id: Int) {
        held = id
        from = drafts.indexOfFirst { it.id == id }
        offset = 0f
        slides.remove(id)
        jobs.remove(id)?.cancel()
    }

    fun drag(dy: Float) {
        if (held == null || step <= 0f) return
        offset = (offset + dy).coerceIn(-from * step, (drafts.lastIndex - from) * step)
        // Near an edge of the scrolled area, scroll on and carry the row with it.
        val top = from * step + offset - scroll.value
        val bottom = top + step
        val over = when {
            top < 0f -> top
            bottom > viewport -> bottom - viewport
            else -> 0f
        }
        if (over != 0f) {
            offset = (offset + scroll.dispatchRawDelta(over)).coerceIn(-from * step, (drafts.lastIndex - from) * step)
        }
        val to = target()
        drafts.forEachIndexed { i, draft ->
            if (draft.id == held) return@forEachIndexed
            slideTo(
                draft.id,
                when {
                    i in (from + 1)..to -> -step
                    i in to until from -> step
                    else -> 0f
                },
            )
        }
    }

    fun drop() {
        val id = held ?: return
        val to = target()
        jobs.values.forEach { it.cancel() }
        jobs.clear()
        targets.clear()
        slides.clear()
        if (to != from) drafts.add(to, drafts.removeAt(from))
        slides[id] = offset - (to - from) * step
        held = null
        slideTo(id, 0f)
    }

    /** For accessibility services, which can't drag. */
    fun move(id: Int, by: Int): Boolean {
        val i = drafts.indexOfFirst { it.id == id }
        val j = i + by
        if (i < 0 || j !in drafts.indices) return false
        drafts.add(j, drafts.removeAt(i))
        return true
    }

    private fun target(): Int = (from + (offset / step).roundToInt()).coerceIn(0, drafts.lastIndex)

    private fun slideTo(id: Int, target: Float) {
        if ((targets[id] ?: 0f) == target && (slides[id] ?: 0f) == target) return
        if (targets[id] == target && jobs[id]?.isActive == true) return
        targets[id] = target
        jobs.remove(id)?.cancel()
        val start = slides[id] ?: 0f
        jobs[id] = scope.launch {
            animate(start, target, animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) { value, _ ->
                slides[id] = value
            }
        }
    }
}

/**
 * The thinking levels as a list, lowest at the top as on the slider; each is
 * sent as `reasoning_effort` exactly as typed. A row's handle drags it to a
 * new place. Blank and repeated levels are dropped on save. The list scrolls
 * within a capped height rather than growing the dialog. Below it, whether
 * past thinking is sent back.
 */
@Composable
internal fun AdvancedDialog(
    levels: List<String>,
    replayReasoning: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (levels: List<String>, replayReasoning: Boolean) -> Unit,
) {
    var nextId by remember { mutableIntStateOf(levels.size) }
    val drafts = rememberLevelDrafts(levels)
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
                LevelEditor(drafts, newId = { nextId++ })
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

@Composable
internal fun rememberLevelDrafts(levels: List<String>): SnapshotStateList<LevelDraft> =
    remember { mutableStateListOf(*levels.mapIndexed { i, level -> LevelDraft(i, level) }.toTypedArray()) }

/**
 * [drafts] as a list of editable rows with an Add button below. The list
 * scrolls within a capped height rather than growing the dialog; [newId] hands
 * out ids no draft has used.
 */
@Composable
internal fun LevelEditor(drafts: SnapshotStateList<LevelDraft>, newId: () -> Int) {
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val reorder = remember { LevelReorder(drafts, scroll, scope) }
    val gap = 6.dp
    val gapPx = with(LocalDensity.current) { gap.toPx() }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Capped so a long list scrolls in place instead of growing the dialog.
        Column(
            verticalArrangement = Arrangement.spacedBy(gap),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 280.dp)
                .onSizeChanged { reorder.viewport = it.height.toFloat() }
                .verticalScroll(scroll),
        ) {
            drafts.forEach { draft ->
                key(draft.id) {
                    LevelRow(
                        draft = draft,
                        reorder = reorder,
                        modifier = Modifier.onSizeChanged { reorder.step = it.height + gapPx },
                        onRemove = { drafts.remove(draft) },
                    )
                }
            }
        }
        TextButton(
            onClick = {
                drafts += LevelDraft(newId(), "", focusOnAdd = true)
                scope.launch {
                    // After the new row is laid out, so the end includes it.
                    withFrameNanos { }
                    scroll.animateScrollTo(scroll.maxValue)
                }
            },
        ) {
            Icon(AddIcon, contentDescription = null, modifier = Modifier.size(18.dp))
            Text(
                stringResource(R.string.thinking_add_level),
                modifier = Modifier.padding(start = 8.dp),
            )
        }
    }
}

/** One level: a handle to drag it, its text edited in place and a cross to remove it. */
@Composable
private fun LevelRow(
    draft: LevelDraft,
    reorder: LevelReorder,
    modifier: Modifier = Modifier,
    onRemove: () -> Unit,
) {
    val focus = remember { FocusRequester() }
    // The dialog's own window; the caller's focus manager can't clear focus in here.
    val focusManager = LocalFocusManager.current
    LaunchedEffect(Unit) { if (draft.focusOnAdd) focus.requestFocus() }
    // As AutoSaveTextField: the field only asks for its caret line, and asks before
    // the keyboard has taken its space, so re-ask for the whole row while the inset
    // moves, a frame after each change so the shrunken viewport is laid out.
    var focused by remember { mutableStateOf(false) }
    val requester = remember { BringIntoViewRequester() }
    val density = LocalDensity.current
    val ime = WindowInsets.ime
    LaunchedEffect(focused) {
        if (!focused) return@LaunchedEffect
        snapshotFlow { ime.getBottom(density) }.collectLatest {
            withFrameNanos { }
            requester.bringIntoView()
        }
    }
    val colors = MaterialTheme.colorScheme
    val held = reorder.held == draft.id
    val elevation by animateDpAsState(if (held) 6.dp else 0.dp, label = "levelElevation")
    val moveUp = stringResource(R.string.thinking_move_up)
    val moveDown = stringResource(R.string.thinking_move_down)
    Surface(
        shape = RoundedCornerShape(2.dp),
        color = colors.surfaceContainerHighest,
        shadowElevation = elevation,
        modifier = modifier
            .bringIntoViewRequester(requester)
            .zIndex(if (held) 1f else 0f)
            .graphicsLayer { translationY = reorder.translation(draft.id) }
            .semantics {
                customActions = listOf(
                    CustomAccessibilityAction(moveUp) { reorder.move(draft.id, -1) },
                    CustomAccessibilityAction(moveDown) { reorder.move(draft.id, 1) },
                )
            },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(ROW_HEIGHT),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Only the handle drags, so the text stays tappable and the list scrollable. On the
            // left, away from where a thumb scrolls.
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(width = 44.dp, height = ROW_HEIGHT)
                    .pointerInput(draft.id) {
                        detectDragGestures(
                            onDragStart = {
                                focusManager.clearFocus()
                                reorder.start(draft.id)
                            },
                            onDrag = { change, amount ->
                                change.consume()
                                reorder.drag(amount.y)
                            },
                            onDragEnd = reorder::drop,
                            onDragCancel = reorder::drop,
                        )
                    },
            ) {
                Icon(
                    DragIndicatorIcon,
                    contentDescription = stringResource(R.string.thinking_reorder),
                    tint = colors.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
            BasicTextField(
                state = draft.state,
                inputTransformation = StripNewlines,
                lineLimits = TextFieldLineLimits.SingleLine,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
                cursorBrush = SolidColor(colors.primary),
                keyboardOptions = KeyboardOptions(
                    autoCorrectEnabled = false,
                    capitalization = KeyboardCapitalization.None,
                    imeAction = ImeAction.Done,
                ),
                onKeyboardAction = { focusManager.clearFocus() },
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(focus)
                    .onFocusChanged { focused = it.isFocused },
            )
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onRemove),
            ) {
                Icon(
                    CloseIcon,
                    contentDescription = stringResource(R.string.thinking_remove_level),
                    tint = colors.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

private val ROW_HEIGHT = 48.dp

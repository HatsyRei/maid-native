package com.hatsyrei.maidnative.ui.chat

import android.graphics.Rect
import android.view.View
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldDecorator
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.coerceAtMost
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupPositionProvider
import com.hatsyrei.maidnative.R
import com.hatsyrei.maidnative.ui.common.ScrollThumb
import com.hatsyrei.maidnative.ui.common.scrollIndicator

// Roughly what the 320dp menu shows without scrolling.
private const val SEARCH_THRESHOLD = 8

// Keeps the search field and the empty-result message usable for short names.
private val MIN_MENU_WIDTH = 200.dp

// Matches the settings screen padding, so a menu pushed to the edge lines up with the pill.
private val MENU_MARGIN = 16.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ModelSelector(
    models: List<String>,
    selected: String,
    onSelect: (String) -> Unit,
    /** Display names by id; an id without one shows as itself. */
    names: Map<String, String> = emptyMap(),
) {
    if (models.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    // Stays set after closing, so the menu keeps its width through the exit animation.
    var opened by remember { mutableStateOf(false) }
    val query = rememberTextFieldState()
    // Re-keys the position provider so the popup re-places itself when the keyboard moves.
    var visibleBottom by remember { mutableIntStateOf(0) }
    val hostView = LocalView.current
    // Read here, in the activity's composition: the popup's own WindowInsets track its window.
    val hostIme = WindowInsets.ime
    val placeholder = stringResource(R.string.chat_select_model)
    val label = names[selected] ?: selected.ifEmpty { placeholder }
    Box {
        Surface(
            onClick = {
                query.clearText()
                opened = true
                open = true
            },
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    // Measured after the arrow so a tight top bar trims the text, not the icon.
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .widthIn(min = 88.dp, max = 224.dp),
                )
                Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
            }
        }
        val text = query.text.toString()
        val shown = remember(models, names, text) { filterModels(models, text, names) }
        val optionStyle = MaterialTheme.typography.titleSmall
        val measurer = rememberTextMeasurer()
        // Measuring every name is a main-thread pass over the whole list, so it waits
        // for the first open rather than running as soon as the models arrive.
        val textWidths = remember(models, names, optionStyle, measurer) {
            lazy(LazyThreadSafetyMode.NONE) {
                models.associateWith { measurer.measure(names[it] ?: it, optionStyle, maxLines = 1).size.width }
            }
        }
        val widestPx = remember(shown, textWidths, opened) {
            if (opened) shown.maxOfOrNull { textWidths.value.getValue(it) } ?: 0 else 0
        }
        val density = LocalDensity.current
        val gapPx = with(density) { 4.dp.roundToPx() }
        val maxMenuWidth = with(density) { LocalWindowInfo.current.containerSize.width.toDp() } - MENU_MARGIN * 2
        // Option padding (12dp) plus menu padding (6dp) on each side.
        val menuWidth = (with(density) { widestPx.toDp() } + 36.dp)
            .coerceIn(MIN_MENU_WIDTH.coerceAtMost(maxMenuWidth), maxMenuWidth)
        val animatedWidth = remember { Animatable(menuWidth, Dp.VectorConverter) }
        var wasOpen by remember { mutableStateOf(false) }
        LaunchedEffect(menuWidth, open) {
            // Opening clears the query; jump to the full list's width instead of growing into it.
            val animate = open && wasOpen
            wasOpen = open
            if (animate) animatedWidth.animateTo(menuWidth) else animatedWidth.snapTo(menuWidth)
        }
        val marginPx = with(density) { MENU_MARGIN.roundToPx() }
        val provider = remember(gapPx, marginPx, visibleBottom) { BelowAnchorPositionProvider(gapPx, marginPx) }
        MenuPopup(
            expanded = open,
            popupPositionProvider = provider,
            transformOrigin = TransformOrigin(0.5f, 0f),
            onDismissRequest = { open = false },
            modifier = Modifier
                // Read during layout so the animation re-measures without recomposing.
                .layout { measurable, constraints ->
                    val w = animatedWidth.value.roundToPx()
                    val placeable = measurable.measure(constraints.copy(minWidth = w, maxWidth = w))
                    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
                }
                .heightIn(max = 320.dp),
            header = if (models.size > SEARCH_THRESHOLD) {
                { ModelSearchField(query, hostView, hostIme, onFrameChange = { visibleBottom = it }) }
            } else {
                null
            },
        ) {
            // A fresh state per query so a narrowed list starts at its first match.
            val listState = remember(text) { LazyListState() }
            LazyColumn(state = listState, modifier = Modifier.scrollIndicator(listState, ScrollThumb.color)) {
                items(shown) { model ->
                    MenuOption(
                        text = names[model] ?: model,
                        textColor = if (model == selected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        onClick = {
                            open = false
                            onSelect(model)
                        },
                    )
                }
            }
            if (shown.isEmpty()) {
                Text(
                    text = stringResource(R.string.chat_no_matching_models),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(12.dp),
                )
            }
        }
    }
}

/**
 * Every whitespace-separated term must appear, so "qwen 30b q4" finds quantised
 * variants. A model with a display name matches on it as well as on its id.
 */
internal fun filterModels(models: List<String>, query: String, names: Map<String, String> = emptyMap()): List<String> {
    val terms = query.split(' ').filter { it.isNotEmpty() }
    if (terms.isEmpty()) return models
    return models.filter { model ->
        val name = names[model]
        terms.all { model.contains(it, ignoreCase = true) || name?.contains(it, ignoreCase = true) == true }
    }
}

// The popup only re-fits to the visible frame when its own size changes, so the frame is
// re-read whenever the keyboard's inset moves. Both windows' insets are watched, since
// which of them hears about the keyboard varies by Android version; polling every frame
// instead kept the app rendering at full refresh rate for as long as the field had focus.
@Composable
private fun ModelSearchField(
    state: TextFieldState,
    hostView: View,
    hostIme: WindowInsets,
    onFrameChange: (Int) -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val popupView = LocalView.current
    val popupIme = WindowInsets.ime
    val density = LocalDensity.current
    val frameChanged by rememberUpdatedState(onFrameChange)
    LaunchedEffect(focused, density) {
        if (!focused) return@LaunchedEffect
        val frame = Rect()
        var bottom = -1
        snapshotFlow { hostIme.getBottom(density) to popupIme.getBottom(density) }.collect {
            hostView.getWindowVisibleDisplayFrame(frame)
            if (frame.bottom != bottom) {
                bottom = frame.bottom
                frameChanged(bottom)
                popupView.requestLayout()
            }
        }
    }
    BasicTextField(
        state = state,
        modifier = Modifier
            .fillMaxWidth()
            .onFocusChanged { focused = it.isFocused },
        textStyle = MaterialTheme.typography.titleSmall.copy(
            color = MaterialTheme.colorScheme.onSurface,
        ),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        lineLimits = TextFieldLineLimits.SingleLine,
        // Model IDs are not prose.
        keyboardOptions = KeyboardOptions(
            autoCorrectEnabled = false,
            capitalization = KeyboardCapitalization.None,
            imeAction = ImeAction.Done,
        ),
        decorator = TextFieldDecorator { innerTextField ->
            Row(
                modifier = Modifier
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .padding(horizontal = 18.dp, vertical = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Filled.Search,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Box(contentAlignment = Alignment.CenterStart) {
                    if (state.text.isEmpty()) {
                        Text(
                            text = stringResource(R.string.chat_search_models),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    innerTextField()
                }
            }
        },
    )
}

/**
 * Centers the popup on the anchor just below it, kept [margin] inside the window's
 * edges; a pill near an edge therefore gets a menu flush with that margin.
 */
internal class BelowAnchorPositionProvider(
    private val gap: Int,
    private val margin: Int,
) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val centered = anchorBounds.left + (anchorBounds.width - popupContentSize.width) / 2
        val maxX = windowSize.width - margin - popupContentSize.width
        val x = if (maxX >= margin) {
            centered.coerceIn(margin, maxX)
        } else {
            ((windowSize.width - popupContentSize.width) / 2).coerceAtLeast(0)
        }
        val y = anchorBounds.bottom + gap
        return IntOffset(
            x,
            y.coerceIn(0, (windowSize.height - popupContentSize.height).coerceAtLeast(0)),
        )
    }
}

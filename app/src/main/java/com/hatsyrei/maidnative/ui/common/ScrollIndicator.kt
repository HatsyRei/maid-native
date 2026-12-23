package com.hatsyrei.maidnative.ui.common

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/**
 * How every scroll thumb in the app looks, whether the chat's draggable one or
 * a menu's [scrollIndicator], so they read as one family.
 */
object ScrollThumb {
    val Width = 4.dp

    val color: Color
        @Composable @ReadOnlyComposable
        get() = MaterialTheme.colorScheme.outlineVariant
}

/**
 * A passive thumb at the end edge for a short capped list, shown for as long
 * as [state] can scroll rather than only mid-scroll: an untouched list is when
 * the user needs telling there is more. Goes before the `verticalScroll` it
 * tracks, so it draws over the viewport.
 */
fun Modifier.scrollIndicator(state: ScrollState, color: Color): Modifier = drawWithContent {
    drawContent()
    val max = state.maxValue
    if (max <= 0 || max == Int.MAX_VALUE) return@drawWithContent
    drawThumb(scrolled = state.value.toFloat(), max = max.toFloat(), viewport = size.height, color = color)
}

/**
 * [scrollIndicator] for a lazy list of like-sized rows, such as a menu of
 * single-line options: the rows in view stand in for the rest, which is exact
 * when they match. Goes on the list itself.
 */
fun Modifier.scrollIndicator(state: LazyListState, color: Color): Modifier = drawWithContent {
    drawContent()
    val info = state.layoutInfo
    val items = info.visibleItemsInfo
    if (items.isEmpty()) return@drawWithContent
    val pitch = items.sumOf { it.size }.toFloat() / items.size + info.mainAxisItemSpacing
    val viewport = (info.viewportEndOffset - info.viewportStartOffset).toFloat()
    val content = info.totalItemsCount * pitch - info.mainAxisItemSpacing +
        info.beforeContentPadding + info.afterContentPadding
    val max = content - viewport
    if (max <= 0f) return@drawWithContent
    val scrolled = state.firstVisibleItemIndex * pitch + state.firstVisibleItemScrollOffset
    drawThumb(scrolled.coerceIn(0f, max), max, viewport, color)
}

private fun DrawScope.drawThumb(scrolled: Float, max: Float, viewport: Float, color: Color) {
    val width = ScrollThumb.Width.toPx()
    val inset = 2.dp.toPx()
    val thumb = (viewport * viewport / (viewport + max)).coerceAtLeast(24.dp.toPx()).coerceAtMost(viewport)
    val top = (viewport - thumb) * scrolled / max
    val x = if (layoutDirection == LayoutDirection.Ltr) size.width - width - inset else inset
    drawRoundRect(
        color = color,
        topLeft = Offset(x, top),
        size = Size(width, thumb),
        cornerRadius = CornerRadius(width / 2),
    )
}

package com.hatsyrei.maidnative.ui.markdown

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.CollectionInfo
import androidx.compose.ui.semantics.CollectionItemInfo
import androidx.compose.ui.semantics.collectionInfo
import androidx.compose.ui.semantics.collectionItemInfo
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.mikepenz.markdown.compose.LocalMarkdownColors
import com.mikepenz.markdown.compose.LocalMarkdownDimens
import com.mikepenz.markdown.compose.elements.MarkdownDivider
import com.mikepenz.markdown.compose.elements.MarkdownTableBasicText
import org.intellij.markdown.ast.ASTNode
import org.intellij.markdown.flavours.gfm.GFMElementTypes.HEADER
import org.intellij.markdown.flavours.gfm.GFMElementTypes.ROW
import org.intellij.markdown.flavours.gfm.GFMTokenTypes.CELL

/** Widest a column may grow just to keep its longest word on one line; longer words break. */
private val MaxUnbreakableColumnWidth = 240.dp

/**
 * GFM table with content-sized columns, replacing the renderer's table, which gives every
 * column the same fixed width and ellipsizes cells to one line (#14). Columns are sized by
 * [tableColumnWidths]; the table scrolls horizontally when they don't fit the bubble.
 */
@Composable
internal fun ChatMarkdownTable(content: String, node: ASTNode, style: TextStyle) {
    // Header first, then body rows; a row may have more or fewer cells than the header.
    val grid = remember(node) {
        node.children
            .filter { it.type == HEADER || it.type == ROW }
            .map { row -> row.children.filter { it.type == CELL } }
    }
    val columns = grid.firstOrNull()?.size ?: 0
    if (columns == 0) return
    val rows = grid.size
    val headerStyle = remember(style) { style.copy(fontWeight = FontWeight.Bold) }
    val dimens = LocalMarkdownDimens.current

    BoxWithConstraints(
        Modifier.background(
            LocalMarkdownColors.current.tableBackground,
            RoundedCornerShape(dimens.tableCornerSize),
        ),
    ) {
        val viewport = constraints.maxWidth
        Layout(
            content = {
                grid.forEachIndexed { r, cells ->
                    repeat(columns) { c ->
                        Box(
                            Modifier
                                .padding(dimens.tableCellPadding)
                                .semantics {
                                    if (r == 0) heading()
                                    collectionItemInfo = CollectionItemInfo(r, 1, c, 1)
                                },
                        ) {
                            cells.getOrNull(c)?.let { cell ->
                                MarkdownTableBasicText(
                                    content = content,
                                    cell = cell,
                                    style = if (r == 0) headerStyle else style,
                                    maxLines = Int.MAX_VALUE,
                                )
                            }
                        }
                    }
                }
                MarkdownDivider()
            },
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .semantics { collectionInfo = CollectionInfo(rows, columns) },
        ) { measurables, _ ->
            val cellCount = rows * columns
            val minWidths = IntArray(columns)
            val maxWidths = IntArray(columns)
            for (i in 0 until cellCount) {
                val c = i % columns
                minWidths[c] = maxOf(minWidths[c], measurables[i].minIntrinsicWidth(Constraints.Infinity))
                maxWidths[c] = maxOf(maxWidths[c], measurables[i].maxIntrinsicWidth(Constraints.Infinity))
            }
            val widths = tableColumnWidths(
                minWidths, maxWidths, viewport, MaxUnbreakableColumnWidth.roundToPx(),
            )
            val placeables = List(cellCount) { i ->
                measurables[i].measure(Constraints.fixedWidth(widths[i % columns]))
            }
            val rowHeights = IntArray(rows) { r ->
                (0 until columns).maxOf { c -> placeables[r * columns + c].height }
            }
            val tableWidth = widths.sum()
            val divider = measurables[cellCount].measure(Constraints.fixedWidth(tableWidth))

            layout(tableWidth, rowHeights.sum() + divider.height) {
                var y = 0
                for (r in 0 until rows) {
                    var x = 0
                    for (c in 0 until columns) {
                        val cell = placeables[r * columns + c]
                        cell.place(x, y + (rowHeights[r] - cell.height) / 2)
                        x += widths[c]
                    }
                    y += rowHeights[r]
                    if (r == 0) {
                        divider.place(0, y)
                        y += divider.height
                    }
                }
            }
        }
    }
}

/**
 * Column widths in the spirit of a browser's automatic table layout.
 *
 * [minWidths] are each column's longest unbreakable run (capped at [cap], beyond which a word
 * breaks mid-word) and [maxWidths] its widest single-line cell. If every column fits on one
 * line within [available], columns get exactly that. Otherwise the space left after the
 * minimums is shared out in proportion to how much each column wants to grow, so text wraps
 * to fit. If even the minimums overflow, the table scrolls anyway, so columns take a readable
 * width (single-line up to [cap]) instead of being squeezed to their longest word.
 */
internal fun tableColumnWidths(
    minWidths: IntArray,
    maxWidths: IntArray,
    available: Int,
    cap: Int,
): IntArray {
    val mins = IntArray(minWidths.size) { minOf(minWidths[it], cap) }
    val maxs = IntArray(maxWidths.size) { maxOf(maxWidths[it], mins[it]) }
    val sumMax = maxs.sumOf { it.toLong() }
    if (sumMax <= available) return maxs
    val sumMin = mins.sumOf { it.toLong() }
    if (sumMin >= available) return IntArray(mins.size) { maxOf(mins[it], minOf(maxs[it], cap)) }
    val slack = available - sumMin
    val spread = sumMax - sumMin
    return IntArray(mins.size) { mins[it] + ((maxs[it] - mins[it]) * slack / spread).toInt() }
}

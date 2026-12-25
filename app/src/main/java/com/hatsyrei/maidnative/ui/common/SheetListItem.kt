package com.hatsyrei.maidnative.ui.common

import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape

/**
 * A tappable row in a bottom sheet's list. Transparent so it sits on the sheet's
 * own container, and square in every state: the Material 3 Expressive list item
 * rounds its corners (more so when pressed), which reads oddly on rows that run
 * edge to edge.
 */
@Composable
internal fun SheetListItem(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    supportingContent: @Composable (() -> Unit)? = null,
    leadingContent: @Composable (() -> Unit)? = null,
    trailingContent: @Composable (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    ListItem(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        leadingContent = leadingContent,
        trailingContent = trailingContent,
        supportingContent = supportingContent,
        shapes = ListItemDefaults.shapes(
            shape = RectangleShape,
            selectedShape = RectangleShape,
            pressedShape = RectangleShape,
            focusedShape = RectangleShape,
            hoveredShape = RectangleShape,
            draggedShape = RectangleShape,
        ),
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        content = content,
    )
}

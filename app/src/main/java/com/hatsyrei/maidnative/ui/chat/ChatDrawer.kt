package com.hatsyrei.maidnative.ui.chat

import androidx.compose.animation.animateColor
import androidx.compose.animation.core.Transition
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hatsyrei.maidnative.R
import com.hatsyrei.maidnative.domain.ChatList
import com.hatsyrei.maidnative.domain.ConversationDefaults
import com.hatsyrei.maidnative.domain.tree.MessageNode
import com.hatsyrei.maidnative.ui.icons.AddIcon
import com.hatsyrei.maidnative.ui.icons.ArchiveIcon
import com.hatsyrei.maidnative.ui.icons.FileDownloadIcon
import com.hatsyrei.maidnative.ui.icons.FolderOpenIcon
import com.hatsyrei.maidnative.ui.icons.InfoOutlineIcon
import com.hatsyrei.maidnative.ui.icons.PushPinIcon
import com.hatsyrei.maidnative.ui.icons.PushPinOutlineIcon
import com.hatsyrei.maidnative.ui.icons.SaveAltIcon
import com.hatsyrei.maidnative.ui.icons.UnarchiveIcon

// The inset is what makes the fade safe: it guarantees the list can always be
// scrolled far enough for the last entry to clear the gradient, so the two must
// stay equal — a taller fade would dim that entry permanently.
private val LIST_BOTTOM_INSET = 48.dp
private val LIST_FADE_HEIGHT = 48.dp

private val MENU_ITEM_PADDING = PaddingValues(horizontal = 20.dp, vertical = 0.dp)
private val MENU_ICON_GAP = 8.dp

internal fun chatTitle(node: MessageNode): String =
    (node.metadata["title"] as? String)?.takeIf { it.isNotBlank() } ?: ConversationDefaults.CHAT_TITLE

/**
 * Makes a surface inert for any gesture that *begins* while [blocked] holds, by
 * swallowing it on the Initial pass before any child (or the drawer's own
 * `anchoredDraggable` parent) can claim it. Acting on a surface that is still
 * moving is how taps land on the wrong chat and how menus end up riding the sheet.
 *
 * The decision is latched at DOWN and the gesture is then held to the lift, which
 * is the only shape that matches the framework: `PointerInputEventProcessor` hit
 * tests solely on the down transition, so a node cannot join a gesture already in
 * flight — and one that stops consuming hands it straight back, since a drag node
 * parked in `AwaitGesturePickup` re-arms the moment consumption ends. A gate that
 * is added and removed by recomposition therefore leaks the tail of any gesture
 * that outlives the block; this one never detaches and never re-evaluates.
 */
internal fun Modifier.inertWhile(blocked: () -> Boolean): Modifier =
    pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (!blocked()) return@awaitEachGesture
            down.consume()
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                event.changes.forEach { it.consume() }
            } while (event.changes.any { it.pressed })
        }
    }

/**
 * Confines the drawer's open-swipe to the left [fraction] of the screen.
 *
 * `ModalNavigationDrawer` exposes no way to narrow its drag region — the
 * `anchoredDraggable` sits on its root and covers everything — so this sits on the
 * content, between that root and the chat, and simply enters the same touch-slop
 * race as everyone else, for gestures that begin past the threshold. Depth decides
 * the ties, because the Main pass runs descendant-to-ancestor: the list is below
 * this node and claims a vertical (or 45°) drag first, this node is below the
 * drawer and claims a horizontal one first. So a diagonal swipe from the right
 * still scrolls exactly as it would have; only the drawer is cut out.
 *
 * The slop must match the drawer's own — bidding higher would just hand it the
 * gesture. Once claimed, every change is consumed for the rest of the gesture:
 * `DragGestureNode` parks a stolen gesture in `AwaitGesturePickup` and re-arms the
 * moment consumption stops, so letting up would reopen the door.
 */
internal fun Modifier.restrictDrawerOpenDrag(enabled: () -> Boolean, fraction: Float = 0.5f): Modifier =
    pointerInput(fraction) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            if (!enabled() || down.position.x < size.width * fraction) return@awaitEachGesture
            awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ -> change.consume() }
                ?: return@awaitEachGesture
            while (true) {
                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                if (!change.pressed) break
                change.consume()
            }
        }
    }

/**
 * Follows the chat that just moved up in [roots]. The list holds on to the row it
 * was showing first, which would leave that chat out of sight above it. It now
 * leads either the pinned ones or the rest.
 */
@Composable
private fun rememberChatListState(roots: List<MessageNode>): LazyListState {
    val listState = rememberLazyListState()
    val firstUnpinned = roots.indexOfFirst { !ChatList.isPinned(it) }
    val leading = roots.firstOrNull()?.id to roots.getOrNull(firstUnpinned)?.id
    var shownLeading by rememberSaveable { mutableStateOf(leading) }
    SideEffect {
        if (leading != shownLeading) {
            val moved = if (leading.first != shownLeading.first) 0 else firstUnpinned
            shownLeading = leading
            // The very top, unless so many are pinned that the chat would be below the fold.
            val above = listState.layoutInfo.visibleItemsInfo.size / 2
            listState.requestScrollToItem((moved - above).coerceAtLeast(0))
        }
    }
    return listState
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DrawerContent(
    chats: List<MessageNode>,
    archive: List<MessageNode>,
    showArchive: Boolean,
    activeRoot: String?,
    /** A reply is generating, which holds back every edit to the tree. */
    busy: Boolean,
    settled: () -> Boolean,
    onSelect: (String) -> Unit,
    onNewChat: () -> Unit,
    onPin: (String, Boolean) -> Unit,
    onArchive: (String, Boolean) -> Unit,
    onShowArchive: (Boolean) -> Unit,
    onRename: (String, String) -> Unit,
    onDeleteChat: (String) -> Unit,
    onExport: (String) -> Unit,
    onProperties: (String, String) -> Unit,
    onImport: () -> Unit,
    onBackupAll: () -> Unit,
) {
    ModalDrawerSheet(
        modifier = Modifier
            .fillMaxWidth(0.85f)
            .inertWhile { !settled() },
        drawerContainerColor = Color.Black,
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = if (showArchive) 12.dp else 24.dp, end = 8.dp, top = 12.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (showArchive) {
                        IconButton(onClick = { onShowArchive(false) }) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.action_back),
                            )
                        }
                    }
                    Text(
                        text = stringResource(if (showArchive) R.string.drawer_archive_title else R.string.drawer_title),
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (!showArchive) {
                        DrawerActionChip(stringResource(R.string.drawer_new_chat), AddIcon, onClick = onNewChat)
                        DrawerOverflowMenu(
                            onShowArchive = { onShowArchive(true) },
                            onImport = onImport,
                            onBackupAll = onBackupAll,
                        )
                    }
                }
                HorizontalDivider(modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp))
                // New chats store the English default; show it in the UI language everywhere.
                val defaultTitle = stringResource(R.string.drawer_default_chat_title)
                // Shared by all rows, so that one just added fades in while the last one
                // fades out; an animation of its own would start out highlighted.
                val highlight = updateTransition(activeRoot, label = "activeChat")
                val chatsState = rememberChatListState(chats)
                val archiveState = rememberChatListState(archive)
                val roots = if (showArchive) archive else chats
                // Two lists, each keeping its own scroll position.
                key(showArchive) {
                    LazyColumn(
                        state = if (showArchive) archiveState else chatsState,
                        modifier = Modifier.fillMaxWidth(),
                        contentPadding = PaddingValues(bottom = LIST_BOTTOM_INSET),
                    ) {
                        if (roots.isEmpty()) {
                            item {
                                Text(
                                    text = stringResource(if (showArchive) R.string.drawer_archive_empty else R.string.drawer_empty),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(24.dp),
                                )
                            }
                        }
                        items(roots, key = { it.id }) { root ->
                            val title = chatTitle(root).let {
                                if (it == ConversationDefaults.CHAT_TITLE) defaultTitle else it
                            }
                            DrawerChatItem(
                                id = root.id,
                                title = title,
                                highlight = highlight,
                                pinned = ChatList.isPinned(root),
                                archived = showArchive,
                                busy = busy,
                                onClick = { onSelect(root.id) },
                                onPin = { onPin(root.id, it) },
                                onArchive = { onArchive(root.id, !showArchive) },
                                onRename = { onRename(root.id, title) },
                                onDelete = { onDeleteChat(root.id) },
                                onExport = { onExport(root.id) },
                                onProperties = { onProperties(root.id, title) },
                                // A row fades in only once the ones it displaces have begun to
                                // slide away, and out before others slide in, so names do not overlap.
                                modifier = Modifier.animateItem(
                                    fadeInSpec = tween(220, delayMillis = 90),
                                    fadeOutSpec = tween(90),
                                ),
                            )
                        }
                    }
                }
            }

            // Ramp to the sheet's own colour rather than masking alpha: the
            // container is literal black, so the two composite identically and
            // this costs one quad instead of an offscreen layer per frame.
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(LIST_FADE_HEIGHT)
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black))),
            )
        }
    }
}

/**
 * Fully rounded rather than the chip default, so it reads as part of the
 * drawer's pill language instead of a settings control that wandered in.
 */
@Composable
private fun DrawerActionChip(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
) {
    AssistChip(
        onClick = onClick,
        label = { Text(label) },
        leadingIcon = {
            Icon(
                icon,
                contentDescription = null,
                modifier = Modifier.size(AssistChipDefaults.IconSize),
            )
        },
        shape = RoundedCornerShape(percent = 50),
    )
}

/**
 * The rest is rare next to starting a chat, and spelling it all out side by side
 * is what made the header wrap. An overflow glyph is honest where the old bespoke
 * ones were not: it promises only "more here", and the actions behind it are
 * named in words.
 */
@Composable
private fun DrawerOverflowMenu(onShowArchive: () -> Unit, onImport: () -> Unit, onBackupAll: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.drawer_more_actions))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.drawer_show_archive)) },
                trailingIcon = {
                    Icon(
                        ArchiveIcon,
                        contentDescription = null,
                        modifier = Modifier.padding(start = MENU_ICON_GAP),
                    )
                },
                contentPadding = MENU_ITEM_PADDING,
                onClick = {
                    open = false
                    onShowArchive()
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.action_import)) },
                trailingIcon = {
                    Icon(
                        FolderOpenIcon,
                        contentDescription = null,
                        modifier = Modifier.padding(start = MENU_ICON_GAP),
                    )
                },
                contentPadding = MENU_ITEM_PADDING,
                onClick = {
                    open = false
                    onImport()
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.drawer_export_all)) },
                trailingIcon = {
                    Icon(
                        SaveAltIcon,
                        contentDescription = null,
                        modifier = Modifier.padding(start = MENU_ICON_GAP),
                    )
                },
                contentPadding = MENU_ITEM_PADDING,
                onClick = {
                    open = false
                    onBackupAll()
                },
            )
        }
    }
}

@Composable
private fun DrawerChatItem(
    id: String,
    title: String,
    /** Moves to the id of the chat that is open. */
    highlight: Transition<String?>,
    pinned: Boolean,
    archived: Boolean,
    busy: Boolean,
    onClick: () -> Unit,
    onPin: (Boolean) -> Unit,
    onArchive: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onExport: () -> Unit,
    onProperties: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val menu = rememberTapMenu(remember(id) { "chat:$id" })
    // Fade the pill between focused and unfocused states (RN parity).
    val pillColor by highlight.animateColor(transitionSpec = { tween(450) }, label = "chatPillBg") { active ->
        if (active == id) MaterialTheme.colorScheme.surfaceVariant else Color.Transparent
    }
    val pillTextColor by highlight.animateColor(transitionSpec = { tween(450) }, label = "chatPillText") { active ->
        if (active == id) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
    }
    Box(modifier = modifier.padding(horizontal = 12.dp, vertical = 2.dp)) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = pillColor,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .tapMenuGestures(menu, onTap = onClick)
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = title,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelLarge,
                    // Dim just the label while pressed as the long-press cue.
                    color = if (menu.pressed) pillTextColor.copy(alpha = 0.5f) else pillTextColor,
                    modifier = Modifier.weight(1f),
                )
                if (pinned) {
                    Icon(
                        PushPinIcon,
                        contentDescription = stringResource(R.string.drawer_pinned),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = MENU_ICON_GAP).size(16.dp),
                    )
                }
            }
        }
        // The menu centers on the finger. Its first row was added later, so this
        // leaves the ones below it where users are used to finding them.
        val lift = with(LocalDensity.current) { (MENU_ROW_HEIGHT / 2).toPx() }
        TapContextMenu(
            expanded = menu.expanded,
            touchOffset = menu.touchOffset - Offset(0f, lift),
            onDismiss = menu::close,
        ) {
            if (archived) {
                MenuOption(
                    text = stringResource(R.string.drawer_unarchive),
                    trailingIcon = { Icon(UnarchiveIcon, contentDescription = null) },
                    onClick = { menu.close(); onArchive() },
                )
            } else {
                Row {
                    // As it was when the menu opened, so the icon does not flip while it fades out.
                    val unpin = remember { pinned }
                    MenuIconOption(
                        icon = if (unpin) PushPinIcon else PushPinOutlineIcon,
                        label = stringResource(if (unpin) R.string.drawer_unpin else R.string.drawer_pin),
                        tint = if (unpin) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        onClick = { menu.close(); onPin(!unpin) },
                    )
                    MenuIconOption(
                        icon = ArchiveIcon,
                        label = stringResource(R.string.drawer_archive),
                        onClick = { menu.close(); onArchive() },
                    )
                }
            }
            MenuOption(
                text = stringResource(R.string.action_rename),
                trailingIcon = { Icon(Icons.Filled.Edit, contentDescription = null) },
                enabled = !busy,
                onClick = { menu.close(); onRename() },
            )
            MenuOption(
                text = stringResource(R.string.action_export),
                trailingIcon = { Icon(FileDownloadIcon, contentDescription = null) },
                onClick = { menu.close(); onExport() },
            )
            MenuOption(
                text = stringResource(R.string.drawer_properties),
                trailingIcon = { Icon(InfoOutlineIcon, contentDescription = null) },
                onClick = { menu.close(); onProperties() },
            )
            MenuOption(
                text = stringResource(R.string.action_delete),
                textColor = MaterialTheme.colorScheme.error,
                trailingIcon = {
                    Icon(
                        Icons.Filled.Delete,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                    )
                },
                enabled = !busy,
                onClick = { menu.close(); onDelete() },
            )
        }
    }
}

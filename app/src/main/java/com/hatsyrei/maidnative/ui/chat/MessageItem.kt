package com.hatsyrei.maidnative.ui.chat

import android.content.ClipData
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hatsyrei.maidnative.R
import com.hatsyrei.maidnative.domain.Attachment
import com.hatsyrei.maidnative.domain.stats
import com.hatsyrei.maidnative.domain.tools.LinkedFile
import com.hatsyrei.maidnative.domain.tools.ToolText
import com.hatsyrei.maidnative.domain.tools.linkedFiles
import com.hatsyrei.maidnative.domain.tools.toolCalls
import com.hatsyrei.maidnative.domain.tree.MessageNode
import com.hatsyrei.maidnative.ui.common.Avatar
import com.hatsyrei.maidnative.ui.icons.BookmarksIcon
import com.hatsyrei.maidnative.ui.icons.ContentCopyIcon
import com.hatsyrei.maidnative.ui.markdown.MarkdownText
import com.hatsyrei.maidnative.ui.markdown.StreamingMarkdownText
import com.hatsyrei.maidnative.ui.markdown.mathParagraphs
import com.hatsyrei.maidnative.ui.markdown.textWithMath
import com.hatsyrei.maidnative.ui.theme.LocalChatAppearance
import com.hatsyrei.maidnative.ui.theme.chatBubbleColor
import com.mikepenz.markdown.model.StreamingMarkdownState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The card every row in the thread sits in. [gestures] rather than the usual
 * `modifier` because it must land between the backgrounds and the padding: the
 * touch area has to cover the padding, and the press dim has to sit above the
 * container colour.
 */
@Composable
private fun MessageCard(
    pressed: Boolean,
    gestures: Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(chatBubbleColor(), shape)
            // Darken (dim) the card while pressed as the long-press cue.
            .background(if (pressed) Color.Black.copy(alpha = 0.18f) else Color.Transparent, shape)
            .then(gestures)
            .padding(14.dp),
        content = content,
    )
}

/**
 * The conversation's system node, shown as the first card in the thread — the
 * root of every tree *is* the system message, so this stops the UI from hiding
 * the one setting that shapes every reply. Collapsed to a single line by default
 * so a long persona stays a header instead of burying the conversation.
 */
@Composable
internal fun SystemPromptCard(
    prompt: String,
    enabled: Boolean,
    onEdit: () -> Unit,
    onPresets: () -> Unit,
    title: String = stringResource(R.string.chat_system),
) {
    var expanded by remember { mutableStateOf(false) }
    var pressed by remember { mutableStateOf(false) }
    MessageCard(
        pressed = pressed,
        gestures = Modifier.pointerInput(Unit) {
            detectTapGestures(
                onPress = {
                    pressed = true
                    tryAwaitRelease()
                    pressed = false
                },
                onTap = { expanded = !expanded },
            )
        },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f),
            )
            IconButton(
                onClick = onPresets,
                enabled = enabled,
                modifier = Modifier.size(28.dp),
            ) {
                Icon(
                    BookmarksIcon,
                    contentDescription = stringResource(R.string.prompt_presets_title),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
            Spacer(Modifier.width(8.dp))
            IconButton(
                onClick = onEdit,
                enabled = enabled,
                modifier = Modifier.size(28.dp),
            ) {
                Icon(
                    Icons.Filled.Edit,
                    contentDescription = stringResource(R.string.chat_edit_system_prompt),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Text(
            text = prompt,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = if (expanded) Int.MAX_VALUE else 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .padding(top = 8.dp)
                .animateContentSize(),
        )
    }
}

@Composable
internal fun MessageItem(
    node: MessageNode,
    siblingIndex: Int,
    siblingCount: Int,
    busy: Boolean,
    ready: Boolean,
    isLatest: Boolean,
    userName: String,
    assistantName: String,
    userAvatar: Painter?,
    assistantAvatar: Painter?,
    onRegenerate: () -> Unit,
    onDelete: () -> Unit,
    onRequestEdit: (revise: Boolean) -> Unit,
    onPrevBranch: () -> Unit,
    onNextBranch: () -> Unit,
    onOpenAttachment: (Attachment) -> Unit,
    onOpenFile: (LinkedFile) -> Unit,
    onUnlinkFile: (LinkedFile) -> Unit,
    onRelinkFile: (LinkedFile) -> Unit,
    grantedFiles: Set<String>?,
    onApproveTools: (ids: List<String>, allow: Boolean, always: Boolean) -> Unit,
    streamingState: StreamingMarkdownState? = null,
    streaming: State<StreamingText?>? = null,
) {
    val isUser = node.role == "user"
    // Read here, so a token recomposes this bubble and nothing above it.
    val live = streaming?.value?.takeIf { it.id == node.id }
    val settledCalls = remember(node.metadata, isUser) {
        if (isUser) emptyMap() else node.toolCalls()
    }
    val calls = live?.calls ?: settledCalls
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val menu = rememberTapMenu(remember(node.id) { "message:${node.id}" })
    val closeMenu = menu::close
    // By position among the reply's traces, so the one still streaming keeps
    // its state once a tool call settles it into the text.
    val expandedThoughts = remember(node.id) { mutableStateMapOf<Int, Boolean>() }

    MessageCard(
        pressed = menu.pressed,
        gestures = Modifier.tapMenuGestures(menu),
    ) {
        Box {
            TapContextMenu(
                expanded = menu.expanded,
                touchOffset = menu.touchOffset,
                onDismiss = closeMenu,
            ) {
                // Regenerate/Revise both kick off a new completion, so they
                // need a usable model on top of an idle stream.
                if (node.role == "assistant") {
                    MenuOption(
                        text = stringResource(R.string.chat_regenerate),
                        trailingIcon = { Icon(Icons.Filled.Refresh, contentDescription = null) },
                        enabled = !busy && ready,
                        onClick = { closeMenu(); onRegenerate() },
                    )
                } else {
                    MenuOption(
                        text = stringResource(R.string.chat_revise),
                        trailingIcon = { Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null) },
                        enabled = !busy && ready,
                        onClick = { closeMenu(); onRequestEdit(true) },
                    )
                }
                MenuOption(
                    text = stringResource(R.string.chat_modify),
                    trailingIcon = { Icon(Icons.Filled.Edit, contentDescription = null) },
                    enabled = !busy,
                    onClick = { closeMenu(); onRequestEdit(false) },
                )
                MenuOption(
                    text = stringResource(R.string.action_copy),
                    trailingIcon = { Icon(ContentCopyIcon, contentDescription = null) },
                    onClick = {
                        closeMenu()
                        scope.launch {
                            clipboard.setClipEntry(
                                ClipEntry(
                                    ClipData.newPlainText(
                                        "message",
                                        ToolText.strip(live?.text ?: node.content, calls.keys),
                                    ),
                                ),
                            )
                        }
                    },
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
                    onClick = { closeMenu(); onDelete() },
                )
            }
        }
        MessageHeader(
            name = if (isUser) userName else assistantName,
            avatar = if (isUser) userAvatar else assistantAvatar,
            controls = { BranchControls(siblingIndex, siblingCount, busy, onPrevBranch, onNextBranch) },
        )
        val attachments = node.attachments
        if (attachments.isNotEmpty()) {
            AttachmentStrip(
                attachments = attachments,
                onOpen = onOpenAttachment,
                modifier = Modifier.padding(top = 10.dp),
            )
        }
        val files = remember(node.metadata) { node.linkedFiles() }
        if (files.isNotEmpty()) {
            LinkedFileRows(
                files = files,
                granted = grantedFiles,
                onOpen = onOpenFile,
                onUnlink = onUnlinkFile,
                onRelink = onRelinkFile,
                modifier = Modifier.padding(top = 10.dp),
            )
        }
        val body = live?.text ?: node.content
        // A streaming reply shows everything up to its last marker as settled
        // segments; only the text after it (and the trace still growing) is live.
        val cut = if (live != null) ToolText.tailStart(body, calls) else body.length
        val segments = remember(if (live != null) cut else body, calls, isUser) {
            val text = body.substring(0, cut)
            when {
                // A user's own `<think>` is what they typed, not a trace.
                isUser -> if (text.isBlank()) emptyList() else listOf(ToolText.Segment.Text(text))
                else -> ToolText.parse(text, calls)
            }
        }
        var thoughts = 0
        for (segment in segments) {
            when (segment) {
                is ToolText.Segment.Text -> MarkdownText(
                    markdown = segment.text,
                    modifier = Modifier.padding(top = 8.dp),
                    deferParse = !isLatest,
                )
                is ToolText.Segment.Calls -> ToolCallsBlock(
                    calls = segment.calls,
                    awaiting = live?.awaiting.orEmpty(),
                    onApprove = onApproveTools,
                    modifier = Modifier.padding(top = 10.dp),
                )
                is ToolText.Segment.Thought -> ReasoningBlock(segment.text, thoughts++, expandedThoughts)
            }
        }
        val growing = live?.reasoning
        if (!growing.isNullOrEmpty()) ReasoningBlock(growing, thoughts, expandedThoughts)
        val tailBlank = if (live != null) {
            (cut until body.length).all { body[it].isWhitespace() }
        } else {
            segments.all { it is ToolText.Segment.Thought }
        }
        if (node.role == "assistant" && tailBlank && busy && isLatest) {
            // Placeholder shown only on the newest assistant bubble while waiting
            // on the endpoint / first tokens. Gated on `busy` so it clears if the
            // stream ends or errors before any tokens arrive.
            val retrying = live?.takeIf { it.retry > 0 }
            Text(
                text = if (retrying != null) stringResource(R.string.chat_retrying, retrying.retry, retrying.retries) else "…",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
            val reason = retrying?.retryReason
            if (!reason.isNullOrBlank()) {
                Text(
                    text = reason,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        } else if (streamingState != null) {
            // Actively streaming: render from the incrementally parsed state so
            // each token re-parses only the trailing block, not the whole reply.
            StreamingMarkdownText(
                state = streamingState,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        // Absent rather than "N/A" when unknown: a label repeated down every
        // message of a pre-stats conversation would be noise, and a reply still
        // streaming has no counts yet, so this doubles as a done marker.
        if (node.role == "assistant") TurnFootnote(node)
    }
}

/**
 * One reasoning trace, collapsed to its toggle. A reply that thinks again after
 * a tool call has one per stretch of thinking, each where it happened.
 */
@Composable
private fun ReasoningBlock(text: String, index: Int, expandedThoughts: MutableMap<Int, Boolean>) {
    val expanded = expandedThoughts[index] == true
    val toggle = { expandedThoughts[index] = !expanded }
    val toggleLabel = stringResource(
        if (expanded) R.string.chat_hide_reasoning else R.string.chat_show_reasoning,
    )
    val arrowRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        label = "reasoningArrow",
    )
    // The whole block (header and body) toggles, not just the label row.
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 10.dp)
            .tapThroughGesture { toggle() }
            .semantics(mergeDescendants = true) {
                role = Role.Button
                onClick(label = toggleLabel) {
                    toggle()
                    true
                }
            },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Filled.KeyboardArrowDown,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.rotate(arrowRotation),
            )
            Text(
                text = toggleLabel,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(expandFrom = Alignment.Top) + fadeIn(),
            exit = shrinkVertically(shrinkTowards = Alignment.Top) + fadeOut(),
        ) {
            // Per paragraph, so a streaming trace rebuilds and re-lays out
            // only the one still growing, not everything above it.
            val paragraphs = remember(text) { mathParagraphs(text) }
            Column(modifier = Modifier.padding(top = 4.dp, start = 4.dp)) {
                for (paragraph in paragraphs) {
                    Text(
                        text = remember(paragraph) { textWithMath(paragraph) },
                        style = MaterialTheme.typography.bodyMedium,
                        fontStyle = FontStyle.Italic,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/** What generating [node] cost, under its body; nothing when it recorded nothing. */
@Composable
private fun ColumnScope.TurnFootnote(node: MessageNode) {
    val resources = LocalResources.current
    val stopped = stringResource(R.string.chat_footnote_stopped)
    val footnote = remember(node.metadata, node.content, resources, stopped) {
        formatTurnFootnote(
            node.stats(),
            node.content,
            tokens = { count, formatted ->
                resources.getQuantityString(R.plurals.chat_footnote_tokens, count, formatted)
            },
            stopped = stopped,
        )
    }
    if (footnote != null) {
        Text(
            text = footnote,
            style = MaterialTheme.typography.labelSmall,
            // Dimmer than any body text, so it reads as chrome rather
            // than as the tail end of the reply.
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
            modifier = Modifier
                .align(Alignment.End)
                .padding(top = 12.dp),
        )
    }
}

/**
 * A compaction card: the text sent in place of everything above it. Collapsed to
 * one line like the system prompt, tap to expand; open while it streams in.
 */
@Composable
internal fun CompactionCard(
    node: MessageNode,
    siblingIndex: Int,
    siblingCount: Int,
    busy: Boolean,
    ready: Boolean,
    onRegenerate: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onPrevBranch: () -> Unit,
    onNextBranch: () -> Unit,
    streamingState: StreamingMarkdownState? = null,
    streaming: State<StreamingText?>? = null,
) {
    val live = streaming?.value?.takeIf { it.id == node.id }
    // Saveable, so a card scrolled out of the list keeps its state when it comes back.
    var expanded by rememberSaveable(node.id) { mutableStateOf(false) }
    // Opened once as it starts streaming, so the summary can be watched; after that it is the user's.
    var opened by rememberSaveable(node.id) { mutableStateOf(false) }
    val generating = live != null
    LaunchedEffect(generating) {
        if (generating && !opened) {
            opened = true
            expanded = true
        }
    }
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val menu = rememberTapMenu(remember(node.id) { "message:${node.id}" })
    val closeMenu = menu::close

    MessageCard(
        pressed = menu.pressed,
        gestures = Modifier.tapMenuGestures(menu, onTap = { expanded = !expanded }),
    ) {
        Box {
            TapContextMenu(
                expanded = menu.expanded,
                touchOffset = menu.touchOffset,
                onDismiss = closeMenu,
            ) {
                MenuOption(
                    text = stringResource(R.string.chat_regenerate),
                    trailingIcon = { Icon(Icons.Filled.Refresh, contentDescription = null) },
                    enabled = !busy && ready,
                    onClick = { closeMenu(); onRegenerate() },
                )
                MenuOption(
                    text = stringResource(R.string.chat_modify),
                    trailingIcon = { Icon(Icons.Filled.Edit, contentDescription = null) },
                    enabled = !busy,
                    onClick = { closeMenu(); onEdit() },
                )
                MenuOption(
                    text = stringResource(R.string.action_copy),
                    trailingIcon = { Icon(ContentCopyIcon, contentDescription = null) },
                    onClick = {
                        closeMenu()
                        scope.launch {
                            clipboard.setClipEntry(
                                ClipEntry(ClipData.newPlainText("message", live?.text ?: node.content)),
                            )
                        }
                    },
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
                    onClick = { closeMenu(); onDelete() },
                )
            }
        }
        MessageHeader(
            name = stringResource(R.string.chat_compaction),
            avatar = null,
            showAvatar = false,
            controls = { BranchControls(siblingIndex, siblingCount, busy, onPrevBranch, onNextBranch) },
        )
        // Blank until the summary itself starts, which a thinking model may take a while over.
        val waiting = live != null && live.text.isBlank()
        // Both halves animate at once, so the card's height runs from one line to the full text.
        AnimatedVisibility(
            visible = !expanded,
            enter = expandVertically(expandFrom = Alignment.Top) + fadeIn(),
            exit = shrinkVertically(shrinkTowards = Alignment.Top) + fadeOut(),
        ) {
            Text(
                text = if (waiting) "…" else live?.text ?: node.content,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(expandFrom = Alignment.Top) + fadeIn(),
            exit = shrinkVertically(shrinkTowards = Alignment.Top) + fadeOut(),
        ) {
            when {
                waiting -> Text(
                    text = "…",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
                // The parser state lives above the list, so collapsing mid-stream loses nothing.
                live != null && streamingState != null -> StreamingMarkdownText(
                    state = streamingState,
                    modifier = Modifier.padding(top = 8.dp),
                )
                else -> MarkdownText(
                    markdown = node.content,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
        // Outside the fold, so the cost shows on a collapsed card too.
        TurnFootnote(node)
    }
}

/** Previous / counter / next, for a message with siblings; nothing for an only child. */
@Composable
private fun RowScope.BranchControls(
    siblingIndex: Int,
    siblingCount: Int,
    busy: Boolean,
    onPrevBranch: () -> Unit,
    onNextBranch: () -> Unit,
) {
    if (siblingCount <= 1) return
    IconButton(
        onClick = onPrevBranch,
        enabled = siblingIndex > 0 && !busy,
        modifier = Modifier.size(28.dp),
    ) {
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowLeft,
            contentDescription = stringResource(R.string.chat_previous_branch),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    Text(
        text = "${siblingIndex + 1} / $siblingCount",
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 4.dp),
    )
    IconButton(
        onClick = onNextBranch,
        enabled = siblingIndex < siblingCount - 1 && !busy,
        modifier = Modifier.size(28.dp),
    ) {
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = stringResource(R.string.chat_next_branch),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * What the user attached to this turn: images as thumbnails, everything else as
 * a named chip.
 */
@Composable
private fun AttachmentStrip(
    attachments: List<Attachment>,
    onOpen: (Attachment) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (attachment in attachments) {
            if (attachment.kind == Attachment.Kind.IMAGE) {
                AttachmentThumbnail(attachment, onOpen = { onOpen(attachment) })
            } else {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    onClick = { onOpen(attachment) },
                ) {
                    Text(
                        text = attachment.name,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .widthIn(max = 180.dp)
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                }
            }
        }
    }
}

/**
 * Decodes off the main thread and only to thumbnail resolution — the stored
 * image is capped at 2 MP, which is still ~8 MB decoded and far more than a
 * 96dp box can show. A missing file (deleted attachment) simply renders nothing.
 */
@Composable
private fun AttachmentThumbnail(attachment: Attachment, onOpen: () -> Unit) {
    // Seeded from the cache so a row scrolling back into view neither re-decodes nor flashes empty.
    val thumbnail by produceState(ThumbnailCache[attachment.path], attachment.path) {
        value = ThumbnailCache[attachment.path]
            ?: withContext(Dispatchers.IO) { decodeThumbnail(attachment.path) }
    }
    val image = thumbnail
    Box(
        modifier = Modifier
            .size(96.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable(onClick = onOpen),
    ) {
        if (image != null) {
            Image(
                bitmap = image,
                contentDescription = attachment.name,
                modifier = Modifier.matchParentSize(),
                contentScale = ContentScale.Crop,
            )
        }
    }
}

private fun decodeThumbnail(path: String): ImageBitmap? = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (minOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= THUMBNAIL_PX) sample *= 2
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    BitmapFactory.decodeFile(path, options)?.asImageBitmap()?.also { ThumbnailCache.put(path, it) }
}.getOrNull()

private const val THUMBNAIL_PX = 288

/** Keyed by path, which is unique per stored attachment, so an entry never goes stale. */
private object ThumbnailCache : LruCache<String, ImageBitmap>(8 * 1024 * 1024) {
    override fun sizeOf(key: String, value: ImageBitmap): Int = value.width * value.height * 4
}

fun clearThumbnailCache() = ThumbnailCache.evictAll()

/**
 * Role label + branch controls. A `weight(1f)` row would squeeze a long custom
 * name against the chevrons, so the name is measured against the full width
 * first and the controls drop to a line of their own when the two don't fit.
 */
@Composable
private fun MessageHeader(
    name: String,
    avatar: Painter?,
    controls: @Composable RowScope.() -> Unit,
    showAvatar: Boolean = true,
) {
    Layout(
        content = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                LocalChatAppearance.current.avatarSize?.takeIf { showAvatar }?.let { size ->
                    Avatar(painter = avatar, name = name, size = size)
                    Spacer(Modifier.width(12.dp))
                }
                Text(
                    text = name,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically, content = controls)
        },
    ) { measurables, constraints ->
        val width = constraints.maxWidth
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val label = measurables[0].measure(loose)
        // Empty when there is a single sibling, which collapses this to the label alone.
        val branch = measurables[1].measure(loose)
        val sameLine = label.width + branch.width <= width
        val height = if (sameLine) {
            maxOf(label.height, branch.height)
        } else {
            label.height + branch.height
        }
        layout(width, height) {
            if (sameLine) {
                label.place(0, (height - label.height) / 2)
                branch.place(width - branch.width, (height - branch.height) / 2)
            } else {
                label.place(0, 0)
                branch.place(width - branch.width, label.height)
            }
        }
    }
}

package com.hatsyrei.maidnative.ui.chat

import android.net.Uri
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.content.MediaType
import androidx.compose.foundation.content.ReceiveContentListener
import androidx.compose.foundation.content.TransferableContent
import androidx.compose.foundation.content.consume
import androidx.compose.foundation.content.contentReceiver
import androidx.compose.foundation.content.hasMediaType
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldDecorator
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.placeCursorAtEnd
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.Create
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupPositionProvider
import com.hatsyrei.maidnative.R
import com.hatsyrei.maidnative.domain.Attachment
import com.hatsyrei.maidnative.domain.Modalities
import com.hatsyrei.maidnative.domain.ShareTypes
import com.hatsyrei.maidnative.domain.TextFiles
import com.hatsyrei.maidnative.domain.Thinking
import com.hatsyrei.maidnative.domain.tools.LinkedFile
import com.hatsyrei.maidnative.ui.common.ScrollThumb
import com.hatsyrei.maidnative.ui.common.scrollIndicator
import com.hatsyrei.maidnative.ui.icons.AddIcon
import com.hatsyrei.maidnative.ui.icons.ArrowUpwardIcon
import com.hatsyrei.maidnative.ui.icons.AudiotrackIcon
import com.hatsyrei.maidnative.ui.icons.CloseIcon
import com.hatsyrei.maidnative.ui.icons.CompressIcon
import com.hatsyrei.maidnative.ui.icons.DescriptionIcon
import com.hatsyrei.maidnative.ui.icons.FolderOpenIcon
import com.hatsyrei.maidnative.ui.icons.FormatQuoteIcon
import com.hatsyrei.maidnative.ui.icons.ImageIcon
import com.hatsyrei.maidnative.ui.theme.LocalNameplate

/**
 * Published so the message list can drop a stale cursor. `stale` is true only
 * once the user has dismissed the keyboard themselves: while it is up, touching
 * the list must neither unfocus nor close it.
 */
@Stable
internal class ComposerFocus {
    var focused by mutableStateOf(false)
        private set
    var keyboardVisible by mutableStateOf(false)
        private set

    val stale: Boolean get() = focused && !keyboardVisible

    internal fun update(focused: Boolean, keyboardVisible: Boolean) {
        this.focused = focused
        this.keyboardVisible = keyboardVisible
    }
}

/**
 * Drops composer focus on the next touch, without consuming it: the tap or
 * scroll that triggers it still behaves normally.
 */
internal fun Modifier.clearFocusOnTouch(
    active: () -> Boolean,
    onClear: () -> Unit,
): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        if (active()) onClear()
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
internal fun Composer(
    enabled: Boolean,
    busy: Boolean,
    focus: ComposerFocus,
    attachments: List<Attachment>,
    files: List<LinkedFile>,
    fileTools: Boolean,
    modalities: Modalities,
    onAttach: (Uri, Attachment.Kind) -> Unit,
    onRemoveAttachment: (Attachment) -> Unit,
    onLinkFiles: (uris: List<Uri>, created: Boolean) -> Unit,
    onRemoveFile: (LinkedFile) -> Unit,
    onOpenAttachment: (Attachment) -> Unit,
    onSubmit: (String) -> Unit,
    onStop: () -> Unit,
    sharedText: String = "",
    onTakeSharedText: () -> Unit = {},
    prefill: String = "",
    onPrefill: (String) -> Unit = {},
    canCompact: Boolean = false,
    onCompact: () -> Unit = {},
    onWriteCompaction: () -> Unit = {},
    thinking: Thinking? = null,
    globalThinking: Thinking = Thinking(),
    thinkingLevels: List<String> = emptyList(),
    onThinking: (Thinking?) -> Unit = {},
    nameplate: Painter? = LocalNameplate.current,
) {
    val input = rememberTextFieldState()
    val text = input.text
    LaunchedEffect(sharedText) {
        if (sharedText.isEmpty()) return@LaunchedEffect
        // After whatever was already typed, which stays.
        input.edit {
            if (asCharSequence().isNotBlank()) append("\n\n")
            append(sharedText)
            placeCursorAtEnd()
        }
        onTakeSharedText()
    }
    val canSend = enabled && (text.isNotBlank() || attachments.isNotEmpty() || files.isNotEmpty())
    val active = busy || canSend

    var editingPrefill by remember { mutableStateOf(false) }
    if (editingPrefill) {
        PrefillDialog(
            initial = prefill,
            onDismiss = { editingPrefill = false },
            onConfirm = {
                onPrefill(it)
                editingPrefill = false
            },
        )
    }

    // Read here rather than in the scaffold so an IME transition invalidates only
    // the composer.
    var focused by remember { mutableStateOf(false) }
    val keyboardVisible = WindowInsets.isImeVisible
    SideEffect { focus.update(focused = focused, keyboardVisible = keyboardVisible) }

    // Nameplate art fills the resting pill and fades out once the user engages
    // with it (focus, or any text present). The second factor fades it back IN
    // when the painter resolves, so the stored art arriving (settings load, or a
    // custom image finishing its off-thread decode) eases in instead of popping.
    val hasChips = attachments.isNotEmpty() || files.isNotEmpty() || prefill.isNotEmpty()
    val engagementAlpha by animateFloatAsState(
        targetValue = if (focused || text.isNotEmpty() || hasChips) 0f else 1f,
        animationSpec = tween(700),
        label = "nameplateAlpha",
    )
    val revealAlpha by animateFloatAsState(
        targetValue = if (nameplate != null) 1f else 0f,
        animationSpec = tween(700),
        label = "nameplateReveal",
    )
    val nameplateAlpha = engagementAlpha * revealAlpha

    val imageReceiver = rememberImageReceiver(modalities, onAttach)

    // Single full-width pill (RN prompt-input-group): the input spans the width
    // and the send/stop button lives inside the pill at the right end.
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 14.dp)
            .clip(RoundedCornerShape(30.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        if (nameplate != null && nameplateAlpha > 0f) {
            Image(
                painter = nameplate,
                contentDescription = null,
                modifier = Modifier.matchParentSize(),
                contentScale = ContentScale.Crop,
                alpha = nameplateAlpha,
            )
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 6.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        ) {
            if (hasChips) {
                AttachmentChips(
                    attachments = attachments,
                    onRemove = onRemoveAttachment,
                    modifier = Modifier.padding(start = 6.dp, end = 6.dp, top = 6.dp, bottom = 2.dp),
                    onOpen = onOpenAttachment,
                    files = files,
                    onRemoveFile = onRemoveFile,
                    prefill = prefill,
                    onOpenPrefill = { editingPrefill = true },
                    onRemovePrefill = { onPrefill("") },
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Bottom,
            ) {
                AttachButton(
                    enabled = enabled,
                    keyboardVisible = keyboardVisible,
                    modalities = modalities,
                    fileTools = fileTools,
                    onPick = onAttach,
                    onLink = onLinkFiles,
                    onPrefill = { editingPrefill = true },
                    canCompact = canCompact,
                    onCompact = onCompact,
                    onWriteCompaction = onWriteCompaction,
                    thinking = thinking,
                    globalThinking = globalThinking,
                    thinkingLevels = thinkingLevels,
                    onThinking = onThinking,
                )
                BasicTextField(
                    state = input,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(max = 120.dp)
                        .contentReceiver(imageReceiver)
                        .onFocusChanged { focused = it.isFocused },
                    textStyle = MaterialTheme.typography.bodyLarge.copy(
                        color = MaterialTheme.colorScheme.onSurface,
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 5),
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Sentences,
                    ),
                    decorator = TextFieldDecorator { innerTextField ->
                        Box(
                            modifier = Modifier.padding(vertical = 12.dp),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            if (text.isEmpty()) {
                                Text(
                                    text = stringResource(R.string.chat_message_placeholder),
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            innerTextField()
                        }
                    },
                )
                // Fades to fully transparent rather than the pill colour so the
                // nameplate is not punched out by an opaque circle at rest.
                val fabColor by animateColorAsState(
                    targetValue = if (active) Color.White else Color.White.copy(alpha = 0f),
                    animationSpec = tween(400),
                    label = "fabColor",
                )
                val arrowTint by animateColorAsState(
                    targetValue = if (canSend) Color.Black else MaterialTheme.colorScheme.onSurfaceVariant,
                    animationSpec = tween(400),
                    label = "arrowTint",
                )
                Box(modifier = Modifier.background(fabColor, CircleShape)) {
                    IconButton(
                        onClick = {
                            if (busy) {
                                onStop()
                            } else if (canSend) {
                                onSubmit(text.toString())
                                input.clearText()
                            }
                        },
                        enabled = active,
                    ) {
                        Crossfade(targetState = busy, animationSpec = tween(400), label = "sendStop") { streaming ->
                            // Fixed-size, center-aligned box so the small stop square stays
                            // centered during the crossfade instead of snapping from the
                            // top-start corner of the larger send arrow's bounds.
                            Box(
                                modifier = Modifier.size(24.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (streaming) {
                                    // Perfectly square = stop (material-icons-core has no Stop glyph).
                                    Box(
                                        modifier = Modifier
                                            .size(13.dp)
                                            .background(Color.Black),
                                    )
                                } else {
                                    Icon(
                                        ArrowUpwardIcon,
                                        contentDescription = stringResource(R.string.chat_send),
                                        tint = arrowTint,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Turns an image arriving through the text field — a clipboard paste, a
 * keyboard's image commit, or a drop — into a staged attachment, so a
 * screenshot copied from any app can be sent without going back through the
 * picker.
 *
 * Only image items are taken, and only when the model has not positively said
 * it cannot see: everything else is handed back so the normal text paste still
 * happens. The listener is remembered because it is the modifier's equality
 * key; the two values it reads are held in state so a fresh one is never
 * needed.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun rememberImageReceiver(
    modalities: Modalities,
    onAttach: (Uri, Attachment.Kind) -> Unit,
): ReceiveContentListener {
    val resolver = LocalContext.current.contentResolver
    val currentModalities by rememberUpdatedState(modalities)
    val currentAttach by rememberUpdatedState(onAttach)
    return remember(resolver) {
        object : ReceiveContentListener {
            override fun onReceive(transferableContent: TransferableContent): TransferableContent? {
                if (!transferableContent.hasMediaType(MediaType.Image)) return transferableContent
                if (!currentModalities.vision.permitted) return transferableContent
                return transferableContent.consume { item ->
                    val uri = item.uri ?: return@consume false
                    // The clip's declared type can be a wildcard, so the item's
                    // own type decides whether this is really an image.
                    val isImage = resolver.getType(uri)?.startsWith("image/") == true
                    if (isImage) currentAttach(uri, Attachment.Kind.IMAGE)
                    isImage
                }
            }
        }
    }
}

/**
 * The `+` at the head of the pill and its attachment menu.
 *
 * A row is greyed out only when the endpoint positively said the model cannot
 * take that modality. Silence leaves it live: most OpenAI-compatible servers
 * describe nothing at all, and a rejected request is a better outcome than a
 * button that can never be pressed. Text files are always offered because they
 * are inlined as prompt text and need no modality at all. Linked files are
 * not copied: the model reaches them through tools, reading and editing the
 * user's own file for the rest of the thread.
 *
 * Compaction and Thinking open a second page in the same popup. Compaction
 * offers Auto (the model writes the card) and Manual (the user does). For
 * Thinking, Default follows the global setting; anything else is this chat's
 * own and stays put when that changes.
 */
@Composable
private fun AttachButton(
    enabled: Boolean,
    keyboardVisible: Boolean,
    modalities: Modalities,
    fileTools: Boolean,
    onPick: (Uri, Attachment.Kind) -> Unit,
    onLink: (uris: List<Uri>, created: Boolean) -> Unit,
    onPrefill: () -> Unit,
    canCompact: Boolean,
    onCompact: () -> Unit,
    onWriteCompaction: () -> Unit,
    thinking: Thinking?,
    globalThinking: Thinking,
    thinkingLevels: List<String>,
    onThinking: (Thinking?) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    var page by remember { mutableStateOf(MenuPage.Main) }
    // Opened over the keyboard, the menu must not take focus: the IME would
    // close and the menu would ride it down to the bottom of the screen.
    var overKeyboard by remember { mutableStateOf(false) }
    // A non-focusable menu sees a tap on `+` as an outside touch and dismisses
    // on the down; the click that follows on the up must not reopen it.
    var pressedAt by remember { mutableLongStateOf(0L) }
    var dismissedAt by remember { mutableLongStateOf(0L) }

    // Back (or anything else) closing the keyboard takes the menu with it.
    LaunchedEffect(keyboardVisible) {
        if (!keyboardVisible && overKeyboard) open = false
    }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let { onPick(it, Attachment.Kind.IMAGE) }
    }
    val audioPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { onPick(it, Attachment.Kind.AUDIO) }
    }
    val textPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { onPick(it, Attachment.Kind.TEXT) }
    }
    val linkPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        onLink(uris, false)
    }
    // octet-stream, so the provider keeps whatever name and extension the user types.
    val newFile = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri ->
        uri?.let { onLink(listOf(it), true) }
    }

    Box {
        IconButton(
            onClick = {
                // `pressedAt` is 0 for non-touch clicks, e.g. accessibility actions.
                if (pressedAt == 0L || dismissedAt < pressedAt) {
                    overKeyboard = keyboardVisible
                    // Reset on open, not close, so the closing menu fades out as it was.
                    page = MenuPage.Main
                    open = true
                }
            },
            enabled = enabled,
            modifier = Modifier.pointerInput(Unit) {
                awaitEachGesture {
                    pressedAt = awaitFirstDown(
                        requireUnconsumed = false,
                        pass = PointerEventPass.Initial,
                    ).uptimeMillis
                    // Final pass: the click has already run on the up by now.
                    waitForUpOrCancellation(pass = PointerEventPass.Final)
                    pressedAt = 0L
                }
            },
        ) {
            Icon(
                AddIcon,
                contentDescription = stringResource(R.string.chat_add_attachment),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        val gapPx = with(LocalDensity.current) { 4.dp.roundToPx() }
        val provider = remember(gapPx) { AboveAnchorPositionProvider(gapPx) }
        MenuPopup(
            expanded = open,
            popupPositionProvider = provider,
            transformOrigin = TransformOrigin(0f, 1f),
            onDismissRequest = {
                open = false
                dismissedAt = SystemClock.uptimeMillis()
            },
            modifier = Modifier.widthIn(min = 148.dp, max = 176.dp),
            focusable = !overKeyboard,
        ) {
            when (page) {
                MenuPage.Main -> {}
                MenuPage.Compaction -> {
                    PageHeader(stringResource(R.string.chat_compaction), onBack = { page = MenuPage.Main })
                    MenuOption(
                        text = stringResource(R.string.chat_compaction_auto),
                        onClick = {
                            open = false
                            onCompact()
                        },
                    )
                    MenuOption(
                        text = stringResource(R.string.chat_compaction_manual),
                        onClick = {
                            open = false
                            onWriteCompaction()
                        },
                    )
                    return@MenuPopup
                }
                MenuPage.Thinking -> {
                    ThinkingPage(
                        thinking = thinking,
                        global = globalThinking,
                        levels = thinkingLevels,
                        onBack = { page = MenuPage.Main },
                        onSelect = {
                            open = false
                            onThinking(it)
                        },
                    )
                    return@MenuPopup
                }
            }
            MenuOption(
                text = stringResource(R.string.chat_attach_image),
                trailingIcon = { Icon(ImageIcon, contentDescription = null) },
                enabled = modalities.vision.permitted,
                onClick = {
                    open = false
                    imagePicker.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                    )
                },
            )
            MenuOption(
                text = stringResource(R.string.chat_attach_audio),
                trailingIcon = { Icon(AudiotrackIcon, contentDescription = null) },
                enabled = modalities.audio.permitted,
                onClick = {
                    open = false
                    audioPicker.launch(ShareTypes.AUDIO_MIME)
                },
            )
            MenuOption(
                text = stringResource(R.string.chat_attach_text_file),
                trailingIcon = { Icon(DescriptionIcon, contentDescription = null) },
                onClick = {
                    open = false
                    textPicker.launch(TextFiles.PICKER_TYPES)
                },
            )
            if (fileTools) {
                HorizontalDivider(modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
                MenuOption(
                    text = stringResource(R.string.chat_link_file),
                    trailingIcon = { Icon(FolderOpenIcon, contentDescription = null) },
                    onClick = {
                        open = false
                        linkPicker.launch(TextFiles.PICKER_TYPES)
                    },
                )
                MenuOption(
                    text = stringResource(R.string.chat_new_file),
                    trailingIcon = { Icon(Icons.Filled.Create, contentDescription = null) },
                    onClick = {
                        open = false
                        newFile.launch("notes.md")
                    },
                )
            }
            HorizontalDivider(modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
            MenuOption(
                text = stringResource(R.string.chat_prefill),
                trailingIcon = { Icon(FormatQuoteIcon, contentDescription = null) },
                onClick = {
                    open = false
                    onPrefill()
                },
            )
            MenuOption(
                text = stringResource(R.string.chat_compaction),
                trailingIcon = { Icon(CompressIcon, contentDescription = null) },
                enabled = canCompact,
                onClick = { page = MenuPage.Compaction },
            )
            MenuOption(
                text = stringResource(R.string.settings_thinking),
                // Primary while the chat holds its own choice, muted while it follows the global one.
                trailingIcon = {
                    Text(
                        text = thinkingLabel(thinking ?: globalThinking),
                        style = MaterialTheme.typography.labelLarge,
                        color = if (thinking != null) MaterialTheme.colorScheme.primary else LocalContentColor.current,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 72.dp),
                    )
                },
                onClick = { page = MenuPage.Thinking },
            )
        }
    }
}

private enum class MenuPage { Main, Compaction, Thinking }

/** Heads a second page of the + menu: back to the first, under [title]. */
@Composable
private fun PageHeader(title: String, onBack: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(interactionSource = interaction, indication = null, onClick = onBack)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowLeft,
            contentDescription = stringResource(R.string.action_back),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 4.dp),
        )
    }
    HorizontalDivider(modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
}

@Composable
private fun thinkingLabel(thinking: Thinking): String = when {
    !thinking.enabled -> stringResource(R.string.thinking_off)
    else -> thinking.effort ?: stringResource(R.string.sampling_auto)
}

/**
 * The chat's Thinking choices: Default (the global setting, named so the user
 * sees what it is), Off, Auto, then the global levels. A level the chat holds
 * that the list no longer has is kept at the end, since it is still what is sent.
 */
@Composable
private fun ColumnScope.ThinkingPage(
    thinking: Thinking?,
    global: Thinking,
    levels: List<String>,
    onBack: () -> Unit,
    onSelect: (Thinking?) -> Unit,
) {
    PageHeader(stringResource(R.string.settings_thinking), onBack)
    val held = thinking?.effort?.takeIf { it !in levels }
    val choices: List<Thinking> = listOf(Thinking.OFF, Thinking()) +
        (levels + listOfNotNull(held)).map { Thinking(effort = it) }
    // Capped so a long level list scrolls rather than running off the screen.
    val scroll = rememberScrollState()
    Column(
        modifier = Modifier
            .heightIn(max = 320.dp)
            .scrollIndicator(scroll, ScrollThumb.color)
            .verticalScroll(scroll),
    ) {
        ThinkingChoice(
            text = stringResource(R.string.chat_thinking_default, thinkingLabel(global)),
            selected = thinking == null,
            onClick = { onSelect(null) },
        )
        choices.forEach { choice ->
            ThinkingChoice(
                text = thinkingLabel(choice),
                selected = thinking == choice,
                onClick = { onSelect(choice) },
            )
        }
    }
}

@Composable
private fun ThinkingChoice(text: String, selected: Boolean, onClick: () -> Unit) {
    MenuOption(
        text = text,
        textColor = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        onClick = onClick,
    )
}

@Composable
internal fun AttachmentChips(
    attachments: List<Attachment>,
    onRemove: (Attachment) -> Unit,
    modifier: Modifier = Modifier,
    onOpen: ((Attachment) -> Unit)? = null,
    files: List<LinkedFile> = emptyList(),
    onRemoveFile: (LinkedFile) -> Unit = {},
    prefill: String = "",
    onOpenPrefill: () -> Unit = {},
    onRemovePrefill: () -> Unit = {},
) {
    Row(
        modifier = modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (prefill.isNotEmpty()) {
            RemovableChip(
                label = prefill.replace('\n', ' '),
                removeDescription = stringResource(R.string.chat_remove_item, stringResource(R.string.chat_prefill_name)),
                onRemove = onRemovePrefill,
                onOpen = onOpenPrefill,
                leadingIcon = FormatQuoteIcon,
            )
        }
        // Tinted apart from attachments: the model gets to edit the user's own file, not a copy.
        for (file in files) {
            RemovableChip(
                label = file.name,
                removeDescription = stringResource(R.string.chat_remove_item, file.name),
                onRemove = { onRemoveFile(file) },
                color = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                leadingIcon = Icons.Filled.Edit,
            )
        }
        for (attachment in attachments) {
            RemovableChip(
                label = attachment.name,
                removeDescription = stringResource(R.string.chat_remove_item, attachment.name),
                onRemove = { onRemove(attachment) },
                onOpen = onOpen?.let { { it(attachment) } },
            )
        }
    }
}

@Composable
internal fun RemovableChip(
    label: String,
    removeDescription: String,
    onRemove: () -> Unit,
    onOpen: (() -> Unit)? = null,
    color: Color = MaterialTheme.colorScheme.surfaceContainerHighest,
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
    leadingIcon: ImageVector? = null,
) {
    Surface(shape = RoundedCornerShape(12.dp), color = color) {
        Row(
            modifier = Modifier.padding(start = 10.dp, end = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (leadingIcon != null) {
                Icon(
                    leadingIcon,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.padding(end = 4.dp).size(14.dp),
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .widthIn(max = 140.dp)
                    .then(if (onOpen == null) Modifier else Modifier.clickable(onClick = onOpen)),
            )
            IconButton(
                onClick = onRemove,
                modifier = Modifier.size(32.dp),
            ) {
                Icon(
                    CloseIcon,
                    contentDescription = removeDescription,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

/** Places the menu directly above the `+` button, since the composer sits at the bottom. */
private class AboveAnchorPositionProvider(private val gap: Int) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset = IntOffset(
        anchorBounds.left.coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0)),
        (anchorBounds.top - gap - popupContentSize.height)
            .coerceIn(0, (windowSize.height - popupContentSize.height).coerceAtLeast(0)),
    )
}

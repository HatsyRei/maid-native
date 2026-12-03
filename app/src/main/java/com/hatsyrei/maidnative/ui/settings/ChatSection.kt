package com.hatsyrei.maidnative.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.dp
import com.hatsyrei.maidnative.R
import com.hatsyrei.maidnative.data.prefs.SettingsRepository
import com.hatsyrei.maidnative.data.store.AvatarStore
import com.hatsyrei.maidnative.domain.PromptPreset
import com.hatsyrei.maidnative.ui.chat.MenuOption
import com.hatsyrei.maidnative.ui.chat.PromptPresetManager
import com.hatsyrei.maidnative.ui.chat.TapContextMenu
import com.hatsyrei.maidnative.ui.common.Avatar
import com.hatsyrei.maidnative.ui.common.rememberAvatar
import com.hatsyrei.maidnative.ui.icons.BookmarksIcon
import com.hatsyrei.maidnative.ui.icons.ImageIcon
import kotlin.math.roundToInt

private val AVATAR_SIZE = 56.dp

/** Display names and pictures used for the role labels on message cards, and the prompt new chats start with. */
@Composable
internal fun ChatSection(
    userName: String,
    assistantName: String,
    userAvatar: Long,
    assistantAvatar: Long,
    avatarSize: Int,
    exportMedia: Boolean,
    systemPrompt: String,
    promptPresets: List<PromptPreset>,
    actions: SettingsActions,
) {
    // A name is read left to right, so a long one should overflow at its tail.
    val user = rememberTextFieldState(userName, TextRange.Zero)
    val assistant = rememberTextFieldState(assistantName, TextRange.Zero)

    Text(stringResource(R.string.settings_chat), style = MaterialTheme.typography.titleMedium)

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        // A labelled OutlinedTextField reserves 8dp above its border for the
        // floating label, so only its bottom edge lines up with the circle.
        verticalAlignment = Alignment.Bottom,
    ) {
        AvatarPicker(
            role = AvatarStore.Role.USER,
            stamp = userAvatar,
            name = user.text.toString(),
            label = stringResource(R.string.settings_your_avatar),
            actions = actions,
        )
        AutoSaveTextField(
            state = user,
            committed = userName,
            label = stringResource(R.string.settings_your_name),
            onCommit = { value ->
                // Normalise locally too: the stored value falls back to the default
                // when blank, and an unchanged fallback wouldn't re-key the field.
                val name = value.trim().ifBlank { SettingsRepository.DEFAULT_USER_NAME }
                user.replaceText(name, caretAtStart = true)
                actions.setUserName(name)
            },
            modifier = Modifier.weight(1f),
            caretAtStart = true,
        )
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        AvatarPicker(
            role = AvatarStore.Role.ASSISTANT,
            stamp = assistantAvatar,
            name = assistant.text.toString(),
            label = stringResource(R.string.settings_assistant_avatar),
            actions = actions,
        )
        AutoSaveTextField(
            state = assistant,
            committed = assistantName,
            label = stringResource(R.string.settings_assistant_name),
            onCommit = { value ->
                val name = value.trim().ifBlank { SettingsRepository.DEFAULT_ASSISTANT_NAME }
                assistant.replaceText(name, caretAtStart = true)
                actions.setAssistantName(name)
            },
            modifier = Modifier.weight(1f),
            caretAtStart = true,
        )
    }

    AvatarSizeSlider(
        size = avatarSize,
        preview = rememberAvatar(AvatarStore.Role.ASSISTANT, assistantAvatar),
        name = assistant.text.toString(),
        onChange = actions.setAvatarSize,
    )

    DefaultSystemPrompt(prompt = systemPrompt, presets = promptPresets, actions = actions)

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(stringResource(R.string.settings_export_media), style = MaterialTheme.typography.bodyLarge)
            Text(
                stringResource(R.string.settings_export_media_summary),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = exportMedia, onCheckedChange = actions.setExportMedia)
    }
}

/**
 * The prompt new chats are seeded with, plus the saved system prompts sheet, where
 * tapping one makes it the default. Existing chats keep their own prompt, so
 * nothing here needs a confirmation.
 */
@Composable
private fun DefaultSystemPrompt(
    prompt: String,
    presets: List<PromptPreset>,
    actions: SettingsActions,
) {
    val field = rememberTextFieldState(prompt)
    var showPresets by remember { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current

    val label = stringResource(R.string.settings_default_system_prompt)
    // Grouped so the parent's 16dp item spacing doesn't separate the subtitle from its field.
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                // The 56dp button pads the subtitle 16dp above and below; on top of the
                // section's 16dp item gap that leaves it nearer the slider than its own
                // field. Lifting the row evens the gaps out at 24dp each.
                .offset(y = (-8).dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            // Same size as the saved endpoints button, so both icons sit 16dp in from the edge.
            IconButton(
                onClick = {
                    // Buttons don't take focus on touch, so commit by hand first.
                    focusManager.clearFocus()
                    showPresets = true
                },
                modifier = Modifier.size(56.dp),
            ) {
                Icon(BookmarksIcon, contentDescription = stringResource(R.string.prompt_presets_title))
            }
        }
        AutoSaveTextField(
            state = field,
            committed = prompt,
            label = null,
            onCommit = { value ->
                // Normalise locally too, as the name fields do: clearing it while the
                // built-in default is already stored wouldn't re-key the field.
                field.replaceText(value.trim().ifEmpty { SettingsRepository.DEFAULT_SYSTEM_PROMPT })
                actions.setDefaultSystemPrompt(value)
            },
            modifier = Modifier
                .fillMaxWidth()
                .semantics { contentDescription = label },
            multiline = true,
        )
    }

    if (showPresets) {
        PromptPresetManager(
            presets = presets,
            current = field.text.toString(),
            onApply = { actions.setDefaultSystemPrompt(it.text) },
            onSave = actions.savePromptPreset,
            onDelete = actions.deletePromptPreset,
            onDismiss = { showPresets = false },
        )
    }
}

/**
 * Size of the pictures on message cards. The stop below [SettingsRepository.MIN_AVATAR_SIZE]
 * hides them; the preview box is fixed at the largest size so dragging doesn't shift the layout.
 */
@Composable
private fun AvatarSizeSlider(
    size: Int,
    preview: Painter?,
    name: String,
    onChange: (Int) -> Unit,
) {
    val hiddenStop = SettingsRepository.MIN_AVATAR_SIZE - SettingsRepository.AVATAR_SIZE_STEP
    val max = SettingsRepository.MAX_AVATAR_SIZE
    var current by remember(size) { mutableIntStateOf(size) }
    val hidden = current == SettingsRepository.AVATAR_HIDDEN
    val label = if (hidden) {
        stringResource(R.string.settings_avatar_size_hidden)
    } else {
        stringResource(R.string.settings_avatar_size_value, current)
    }

    // Grouped so the parent's 16dp item spacing doesn't separate the label from its slider.
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.settings_avatar_size), style = MaterialTheme.typography.bodyLarge)
                Text(
                    label,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Box(modifier = Modifier.size(max.dp), contentAlignment = Alignment.Center) {
                if (!hidden) Avatar(painter = preview, name = name, size = current.dp)
            }
        }
        SlimSlider(
            value = (if (hidden) hiddenStop else current).toFloat(),
            onValueChange = { raw ->
                val next = SettingsRepository.normalizeAvatarSize(raw.roundToInt())
                if (next != current) {
                    current = next
                    onChange(next)
                }
            },
            valueRange = hiddenStop.toFloat()..max.toFloat(),
            steps = (max - hiddenStop) / SettingsRepository.AVATAR_SIZE_STEP - 1,
            modifier = Modifier.semantics { stateDescription = label },
        )
    }
}

/** Preview of the stored picture, tapped to choose a new one or clear it. */
@Composable
private fun AvatarPicker(
    role: AvatarStore.Role,
    stamp: Long,
    name: String,
    label: String,
    actions: SettingsActions,
) {
    var open by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri -> uri?.let { actions.importAvatar(role, it) } }
    val painter = rememberAvatar(role, stamp)
    // The shared menu centres itself on the touch point; this circle is small
    // enough that its middle stands in for wherever the finger landed.
    val density = LocalDensity.current
    val centre = remember(density) {
        val half = with(density) { AVATAR_SIZE.toPx() } / 2f
        Offset(half, half)
    }

    Box {
        Avatar(
            painter = painter,
            name = name,
            size = AVATAR_SIZE,
            modifier = Modifier
                .clip(CircleShape)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
                .clickable { open = true }
                .semantics { contentDescription = label },
        )
        TapContextMenu(
            expanded = open,
            touchOffset = centre,
            onDismiss = { open = false },
        ) {
            MenuOption(
                text = stringResource(
                    if (stamp == 0L) R.string.settings_avatar_select_image else R.string.settings_avatar_change_image,
                ),
                trailingIcon = { Icon(ImageIcon, contentDescription = null) },
                onClick = {
                    open = false
                    picker.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                    )
                },
            )
            MenuOption(
                text = stringResource(R.string.action_remove),
                trailingIcon = { Icon(Icons.Filled.Delete, contentDescription = null) },
                enabled = stamp != 0L,
                onClick = {
                    open = false
                    actions.removeAvatar(role)
                },
            )
        }
    }
}

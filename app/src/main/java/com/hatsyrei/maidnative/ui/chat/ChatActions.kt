package com.hatsyrei.maidnative.ui.chat

import android.net.Uri
import androidx.compose.runtime.Stable
import com.hatsyrei.maidnative.domain.Attachment
import com.hatsyrei.maidnative.domain.Thinking
import com.hatsyrei.maidnative.domain.tools.LinkedFile
import com.hatsyrei.maidnative.domain.tools.ToolCalls

/**
 * Everything the chat screen can ask the view model to do.
 *
 * Passed as one remembered object rather than two dozen loose lambdas: a
 * function reference is a fresh instance on each recomposition, so the loose
 * form made every screen below here unskippable, and adding a single feature
 * meant editing four files' parameter lists.
 */
@Stable
class ChatActions(
    val submit: (String) -> Unit,
    val stop: () -> Unit,
    val attach: (Uri, Attachment.Kind) -> Unit,
    val removeAttachment: (Attachment) -> Unit,
    /** The composer has put the shared text in its field. */
    val takeSharedText: () -> Unit,
    val saveAttachment: (Attachment, Uri) -> Unit,
    val linkFiles: (uris: List<Uri>, created: Boolean) -> Unit,
    val removePendingFile: (LinkedFile) -> Unit,
    /** Stages what the next reply starts with; empty clears it. */
    val setPrefill: (String) -> Unit,
    val unlinkFile: (rootId: String, file: LinkedFile) -> Unit,
    /** Points chat [rootId]'s links to a file at the document picked to replace it. */
    val relinkFile: (rootId: String, file: LinkedFile, uri: Uri) -> Unit,
    val readFile: suspend (LinkedFile) -> String?,
    val newChat: () -> Unit,
    val openSettings: () -> Unit,
    val regenerate: (String) -> Unit,
    /** Asks the model for a compaction card at the end of the active thread. */
    val compact: () -> Unit,
    /** Adds a compaction card the user wrote at the end of the active thread. */
    val writeCompaction: (String) -> Unit,
    /** Sets a chat's context size in tokens; null clears it. */
    val setContextSize: (rootId: String, size: Int?) -> Unit,
    /** Sets the active chat's own Thinking; null makes it follow the global setting. */
    val setChatThinking: (Thinking?) -> Unit,
    val dismissError: () -> Unit,
    /** Hides a chat's context warning until it reaches a level above the one given. */
    val dismissContextWarning: (rootId: String, level: Int) -> Unit,
    val deleteMessage: (String) -> Unit,
    val edit: (String, String, List<Attachment>, ToolCalls?, prefill: String) -> Unit,
    val revise: (String, String, List<Attachment>, prefill: String) -> Unit,
    val prevBranch: (String) -> Unit,
    val nextBranch: (String) -> Unit,
    val selectChat: (String) -> Unit,
    val renameChat: (String, String) -> Unit,
    val setPinned: (rootId: String, pinned: Boolean) -> Unit,
    val setArchived: (rootId: String, archived: Boolean) -> Unit,
    /** Switches the drawer between the archive and the other chats. */
    val showArchive: (Boolean) -> Unit,
    val deleteChat: (String) -> Unit,
    val setSystemPrompt: (String) -> Unit,
    val savePromptPreset: (id: String?, name: String, text: String) -> Unit,
    val deletePromptPreset: (id: String) -> Unit,
    val selectModel: (String) -> Unit,
    val exportFileName: (String) -> String,
    val exportConversation: (String, Uri) -> Unit,
    val importConversations: (List<Uri>) -> Unit,
    val backupAllChats: (Uri) -> Unit,
    /** Decides tool calls waiting for approval; [always] stops asking about their tools. */
    val approveTools: (ids: List<String>, allow: Boolean, always: Boolean) -> Unit,
)

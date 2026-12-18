package com.hatsyrei.maidnative.data.store

import android.net.Uri
import com.hatsyrei.maidnative.domain.ConversationDefaults
import com.hatsyrei.maidnative.domain.tree.Mappings
import com.hatsyrei.maidnative.domain.tree.MessageNode
import com.hatsyrei.maidnative.domain.tree.MessageTree
import com.hatsyrei.maidnative.domain.tree.validateMappings

/**
 * Conversations to and from user-picked files, in the RN app's export format.
 * Blocking: call off the main thread. Holds no state of its own.
 */
class ChatTransfer(
    private val files: ConversationFileStore,
    private val attachments: AttachmentStore,
) {
    /**
     * Suggested export filename for a conversation: its title + `.json`, matching
     * the RN app (`${title || "New Chat"}.json`). Only path separators are
     * stripped so titles like "Steampunk D&D" survive intact.
     */
    fun fileName(root: MessageNode?): String {
        val title = root?.metadata?.get("title") as? String
        val safe = (title?.trim().orEmpty().ifEmpty { ConversationDefaults.CHAT_TITLE }).replace('/', '_')
        return "$safe.json"
    }

    /** Writes one conversation's nodes to [uri]. */
    fun export(nodes: Collection<MessageNode>, uri: Uri, media: Boolean) {
        files.write(uri, encode(nodes, media))
    }

    /** Every conversation into directory [treeUri], one `<title>.json` file per root. */
    fun backup(mappings: Mappings, treeUri: Uri, media: Boolean) {
        val byRoot = mappings.values.groupBy { it.root }
        val exports = MessageTree.getRoots(mappings).asSequence().map { root ->
            fileName(root) to encode(byRoot[root.id].orEmpty(), media)
        }
        files.backup(treeUri, exports)
    }

    /**
     * [mappings] with the conversations in [uris] merged in, mirroring the RN
     * `loadMappings`: each file is parsed, validated, then merged **by original
     * id**, so re-importing the same export is idempotent rather than creating
     * duplicates. A file that cannot be read or parsed is skipped.
     */
    fun import(mappings: Mappings, uris: List<Uri>): Mappings {
        val next = LinkedHashMap(mappings)
        for (uri in uris) {
            val _ = runCatching {
                val parsed = LinkedHashMap<String, MessageNode>()
                for (node in MessageStore.decodeExport(files.read(uri), attachments::importRecord)) {
                    parsed[node.id] = node
                }
                next.putAll(validateMappings(parsed))
            }
        }
        return next
    }

    private fun encode(nodes: Collection<MessageNode>, media: Boolean): String =
        MessageStore.encodeExport(nodes) { attachments.exportRecord(it, media) }
}

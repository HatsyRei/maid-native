package com.hatsyrei.maidnative.domain

import com.hatsyrei.maidnative.domain.tree.Mappings
import com.hatsyrei.maidnative.domain.tree.MessageNode
import com.hatsyrei.maidnative.domain.tree.MessageTree

/**
 * The chats as listed: the main list, with pinned chats on top, and the archive.
 * A chat is pinned, archived or neither, marked on its root like its title.
 */
object ChatList {
    private const val PINNED = "pinned"
    private const val ARCHIVED = "archived"

    fun isPinned(root: MessageNode?): Boolean = root?.metadata?.get(PINNED) == true

    fun isArchived(root: MessageNode?): Boolean = root?.metadata?.get(ARCHIVED) == true

    /** A chat just pinned leads the pinned ones, and one just unpinned leads the rest. */
    fun setPinned(mappings: Mappings, rootId: String, pinned: Boolean): Mappings =
        if (isPinned(mappings[rootId]) == pinned) mappings else mark(mappings, rootId, PINNED.takeIf { pinned })

    /** A chat just archived leads the archive, and one taken out leads the chats that are not pinned. */
    fun setArchived(mappings: Mappings, rootId: String, archived: Boolean): Mappings =
        if (isArchived(mappings[rootId]) == archived) mappings else mark(mappings, rootId, ARCHIVED.takeIf { archived })

    /** Moving the root to the end is what puts the chat first in the list it is now in. */
    private fun mark(mappings: Mappings, rootId: String, key: String?): Mappings {
        val marked = MessageTree.updateContent(mappings, rootId, { it }, { m ->
            val plain = m - PINNED - ARCHIVED
            if (key == null) plain else plain + (key to true)
        })
        return MessageTree.moveToEnd(marked, rootId)
    }

    /** Pinned chats, last pinned first, then the rest by newest message. */
    fun main(mappings: Mappings): List<MessageNode> =
        MessageTree.getRoots(mappings).asReversed().filter(::isPinned) +
            MessageTree.getRootsByRecency(mappings).filterNot { isPinned(it) || isArchived(it) }

    /** Archived chats, last archived first. */
    fun archive(mappings: Mappings): List<MessageNode> =
        MessageTree.getRoots(mappings).asReversed().filter(::isArchived)

    /** The chat to open when there is no other to go by, pinned or not. */
    fun mostRecent(mappings: Mappings): MessageNode? =
        MessageTree.getRootsByRecency(mappings).firstOrNull { !isArchived(it) }
}

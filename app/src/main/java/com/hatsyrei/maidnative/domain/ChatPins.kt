package com.hatsyrei.maidnative.domain

import com.hatsyrei.maidnative.domain.tree.Mappings
import com.hatsyrei.maidnative.domain.tree.MessageNode
import com.hatsyrei.maidnative.domain.tree.MessageTree

/** Chats the user keeps at the top of the list, marked on the chat's root like its title. */
object ChatPins {
    private const val KEY = "pinned"

    fun isPinned(root: MessageNode?): Boolean = root?.metadata?.get(KEY) == true

    /**
     * Either way the root moves to the end, which is what orders the list: a
     * chat just pinned leads the pinned ones, and one just unpinned leads the rest.
     */
    fun set(mappings: Mappings, rootId: String, pinned: Boolean): Mappings {
        val root = mappings[rootId] ?: return mappings
        if (isPinned(root) == pinned) return mappings
        val marked = MessageTree.updateContent(mappings, rootId, { it }, { m -> if (pinned) m + (KEY to true) else m - KEY })
        return MessageTree.moveToEnd(marked, rootId)
    }

    /** Every chat as listed: pinned ones, last pinned first, then the rest by newest message. */
    fun listed(mappings: Mappings): List<MessageNode> =
        MessageTree.getRoots(mappings).asReversed().filter(::isPinned) +
            MessageTree.getRootsByRecency(mappings).filterNot(::isPinned)
}

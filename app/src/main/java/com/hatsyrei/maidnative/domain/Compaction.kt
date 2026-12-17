package com.hatsyrei.maidnative.domain

import com.hatsyrei.maidnative.domain.tree.MessageNode

/**
 * A compaction card: a user-role node flagged in its metadata, whose text stands
 * in for everything before it in the thread. The flag rides in metadata, so the
 * export format is unchanged and the RN app shows the card as a user message.
 */
object Compaction {
    private const val KEY = "compaction"

    const val PROMPT = "Summarize the conversation so far. Your summary will replace it: the " +
        "conversation continues from the summary alone, so keep every fact, name, decision, " +
        "instruction, open question and piece of unfinished work that later messages may rely " +
        "on, and the current state of any story, task or code in progress. If the conversation " +
        "opens with an earlier summary, fold it in. Write in the language of the conversation. " +
        "Reply with the summary only."

    fun isCompaction(node: MessageNode?): Boolean = node?.metadata?.get(KEY) == true

    fun mark(metadata: Map<String, Any?>): Map<String, Any?> = metadata + (KEY to true)

    /** A card may end [thread] (root first): it has a message to follow, and not another card. */
    fun canFollow(thread: List<MessageNode>): Boolean {
        val tail = thread.drop(1).lastOrNull() ?: return false
        return !isCompaction(tail)
    }

    /**
     * What the model is sent of [thread] (root first): the root, then the
     * latest compaction card and everything after it. A blank card stands in
     * for nothing, so it is passed over.
     */
    fun context(thread: List<MessageNode>): List<MessageNode> {
        val start = thread.indexOfLast { isCompaction(it) && it.content.isNotBlank() }
        if (start <= 0) return thread
        return listOf(thread.first()) + thread.subList(start, thread.size)
    }

    /** The request that writes a card after [thread]: its context, plus the ask. */
    fun request(thread: List<MessageNode>): List<MessageNode> {
        val root = thread.firstOrNull()?.root ?: return emptyList()
        return context(thread) + MessageNode(id = "compaction-request", role = "user", content = PROMPT, root = root)
    }
}

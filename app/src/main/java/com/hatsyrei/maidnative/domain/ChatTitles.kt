package com.hatsyrei.maidnative.domain

import com.hatsyrei.maidnative.domain.tree.MessageNode

/** Titles the model writes for a chat still called [ConversationDefaults.CHAT_TITLE]. */
object ChatTitles {
    const val PROMPT = "Write a title for this conversation so far, 3 to 6 words long, in the " +
        "language of the conversation. Reply with the title only: no quotes, no markdown, no " +
        "trailing punctuation."

    /** Longest title kept, in code points. */
    const val MAX_LENGTH = 60

    /** A reply this long is not a title, so the request gives up instead of reading on. */
    const val MAX_REPLY = 1000

    /** A chat that has never been named. Clearing a name in the rename dialog makes it one again. */
    fun untitled(root: MessageNode?): Boolean {
        val title = root?.metadata?.get("title") as? String
        return root != null && (title.isNullOrBlank() || title == ConversationDefaults.CHAT_TITLE)
    }

    /**
     * The thread as the reply just saw it, plus the ask. Keeping the thread
     * unchanged lets a server reuse the prompt it has cached for it, so only the
     * ask itself is new work, and the chat's next turn still finds that cache.
     */
    fun request(conversation: List<MessageNode>): List<MessageNode> {
        val root = conversation.firstOrNull()?.root ?: return emptyList()
        return conversation + MessageNode(id = "title-request", role = "user", content = PROMPT, root = root)
    }

    /** The title in [reply], or null when there is none worth keeping. */
    fun clean(reply: String): String? {
        val line = reply.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: return null
        var title = line
            .replace(MARKDOWN, "")
            .replace(LABEL, "")
            .trim()
            .trim(*QUOTES)
            .trimEnd('.', ':', ';', ',')
            .trim()
            .trim(*QUOTES)
            .replace(SPACES, " ")
            .trim()
        if (title.isEmpty()) return null
        if (title.codePointCount(0, title.length) > MAX_LENGTH) {
            title = title.substring(0, title.offsetByCodePoints(0, MAX_LENGTH - 1)).trimEnd() + "…"
        }
        return title
    }

    private val MARKDOWN = Regex("^(#+|[*_>-]+)\\s*|\\*\\*|__")
    private val LABEL = Regex("^title\\s*:\\s*", RegexOption.IGNORE_CASE)
    private val SPACES = Regex("\\s+")
    private val QUOTES = charArrayOf('"', '\'', '`', '“', '”', '‘', '’', '«', '»', '「', '」')
}

package com.hatsyrei.maidnative.ui.chat

import com.hatsyrei.maidnative.domain.tree.MessageNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SentMessageTest {

    private fun node(id: String, role: String) = MessageNode(id = id, role = role, content = "", root = "r")

    private val thread = listOf(node("u1", "user"), node("a1", "assistant"))

    @Test
    fun `a send anchors the new user message, not the reply added with it`() {
        val after = thread + node("u2", "user") + node("a2", "assistant")
        assertEquals("u2", sentMessage(thread, after)?.id)
    }

    @Test
    fun `a compaction card counts as sent`() {
        assertEquals("c", sentMessage(thread, thread + node("c", "user"))?.id)
    }

    /** Regenerating or revising swaps a node in place: the thread is not extended. */
    @Test
    fun `a replaced branch is not a send`() {
        assertNull(sentMessage(thread, listOf(thread[0], node("a1b", "assistant"))))
        assertNull(sentMessage(thread, listOf(node("u1b", "user"), node("a1c", "assistant"))))
    }

    /** Tool rounds and the reply's final write extend or keep the thread without a user node. */
    @Test
    fun `the reply growing is not a send`() {
        assertNull(sentMessage(thread, thread + node("a2", "assistant")))
        assertNull(sentMessage(thread, thread))
    }

    /** A new chat's first message is already near the top. */
    @Test
    fun `the first message of a chat is not anchored`() {
        assertNull(sentMessage(emptyList(), thread))
    }
}

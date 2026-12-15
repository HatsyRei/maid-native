package com.hatsyrei.maidnative.domain

import com.hatsyrei.maidnative.domain.tree.MessageNode
import org.junit.Assert.assertEquals
import org.junit.Test

class CompactionTest {

    private val root = MessageNode("r", "system", "sys", root = "r")
    private fun user(id: String) = MessageNode(id, "user", id, root = "r")
    private fun reply(id: String) = MessageNode(id, "assistant", id, root = "r")
    private fun card(id: String, content: String = id) =
        MessageNode(id, "user", content, root = "r", metadata = Compaction.mark(emptyMap()))

    private fun ids(nodes: List<MessageNode>) = nodes.map { it.id }

    @Test
    fun `the context starts at the latest card`() {
        val thread = listOf(root, user("u1"), reply("a1"), card("c1"), user("u2"), reply("a2"), card("c2"), user("u3"))
        assertEquals(listOf("r", "c2", "u3"), ids(Compaction.context(thread)))
    }

    @Test
    fun `a blank card is passed over`() {
        val thread = listOf(root, user("u1"), reply("a1"), card("c1"), user("u2"), card("c2", content = " "))
        assertEquals(listOf("r", "c1", "u2", "c2"), ids(Compaction.context(thread)))
    }

    @Test
    fun `a request reads from the previous card and ends with the ask`() {
        val thread = listOf(root, user("u1"), reply("a1"), card("c1"), user("u2"), reply("a2"))
        val request = Compaction.request(thread)
        assertEquals(listOf("r", "c1", "u2", "a2", "compaction-request"), ids(request))
        assertEquals(Compaction.PROMPT, request.last().content)
    }
}

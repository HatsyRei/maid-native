package com.hatsyrei.maidnative.domain

import com.hatsyrei.maidnative.domain.tree.Mappings
import com.hatsyrei.maidnative.domain.tree.MessageTree
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class ChatPinsTest {

    /** Chats a to d, each with one message, so listed d, c, b, a. */
    private val chats: Mappings = listOf("a", "b", "c", "d").fold(LinkedHashMap()) { m: Mappings, id ->
        message(MessageTree.addNode(m, id, "system", "sys"), id, id)
    }

    private fun message(m: Mappings, root: String, parent: String) =
        MessageTree.addNode(m, "$parent+", "user", "hi", root, parent)

    private fun pin(m: Mappings, id: String) = ChatPins.set(m, id, true)

    private fun unpin(m: Mappings, id: String) = ChatPins.set(m, id, false)

    private fun order(m: Mappings) = ChatPins.listed(m).joinToString("") { it.id }

    @Test
    fun theLastPinnedChatComesFirst() {
        val m = pin(pin(chats, "c"), "a")
        assertEquals("acdb", order(m))
        assertSame(m, pin(m, "c"))
    }

    @Test
    fun aNewMessageDoesNotReorderPinnedChats() {
        val m = message(pin(pin(chats, "c"), "a"), "c", "c+")
        assertEquals("acdb", order(m))
        assertEquals("acbd", order(message(m, "b", "b+")))
    }

    @Test
    fun anUnpinnedChatStaysBelowThePinnedOnesUntilAnotherIsNewer() {
        val pinned = pin(pin(chats, "b"), "a")
        assertEquals("abdc", order(unpin(pinned, "b")))
        val m = unpin(pinned, "a")
        assertEquals("badc", order(m))
        assertEquals("bcad", order(message(m, "c", "c+")))
    }
}

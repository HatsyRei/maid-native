package com.hatsyrei.maidnative.domain

import com.hatsyrei.maidnative.domain.tree.MessageNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatTitlesTest {
    private fun root(title: String?) =
        MessageNode("r", "system", "prompt", "r", metadata = title?.let { mapOf("title" to it) } ?: emptyMap())

    @Test fun `strips the decoration models put around a title`() {
        assertEquals("Greeting", ChatTitles.clean("Greeting"))
        assertEquals("Trip to Kyoto", ChatTitles.clean("\n**Title:** \"Trip to Kyoto.\"\n\nHope that helps!"))
        assertEquals("Rust borrow checker", ChatTitles.clean("# Rust   borrow checker"))
        assertEquals("安卓应用开发", ChatTitles.clean("「安卓应用开发」"))
    }

    @Test fun `an empty reply gives no title`() {
        assertNull(ChatTitles.clean(" \n\n "))
        assertNull(ChatTitles.clean("**\"\"**"))
    }

    @Test fun `a long title is cut without splitting a surrogate pair`() {
        val title = ChatTitles.clean("🐕".repeat(80))!!
        assertEquals("🐕".repeat(ChatTitles.MAX_LENGTH - 1) + "…", title)
    }

    @Test fun `only a chat that was never named is untitled`() {
        assertTrue(ChatTitles.untitled(root(ConversationDefaults.CHAT_TITLE)))
        assertTrue(ChatTitles.untitled(root(null)))
        assertFalse(ChatTitles.untitled(root("Recipes")))
        assertFalse(ChatTitles.untitled(null))
    }

    @Test fun `the request is the thread unchanged plus the ask`() {
        val thread = listOf(root(null), MessageNode("u", "user", "Hi", "r", parent = "r"))
        val request = ChatTitles.request(thread)
        assertEquals(thread, request.dropLast(1))
        assertEquals("user", request.last().role)
        assertEquals(ChatTitles.PROMPT, request.last().content)
    }
}

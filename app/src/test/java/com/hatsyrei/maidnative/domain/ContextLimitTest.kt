package com.hatsyrei.maidnative.domain

import com.hatsyrei.maidnative.domain.tree.MessageNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ContextLimitTest {

    @Test
    fun `warns from 80 percent, again from 95, and not without both figures`() {
        assertEquals(0, ContextLimit.level(1637, 2048))
        assertEquals(1, ContextLimit.level(1639, 2048))
        assertEquals(2, ContextLimit.level(1946, 2048))
        assertEquals(2, ContextLimit.level(3013, 2048))
        assertEquals(0, ContextLimit.level(null, 2048))
        assertEquals(0, ContextLimit.level(1900, null))
    }

    @Test
    fun `only a positive whole number is a size`() {
        assertEquals(2048, ContextLimit.parse(" 2048 "))
        assertNull(ContextLimit.parse(""))
        assertNull(ContextLimit.parse("0"))
        assertNull(ContextLimit.parse("-5"))
        assertNull(ContextLimit.parse("2k"))
        assertNull(ContextLimit.parse("99999999999"))
    }

    @Test
    fun `a size round-trips through the root's metadata, and null clears it`() {
        val metadata = ContextLimit.writeInto(4096, mapOf("title" to "Chat"))
        assertEquals(4096, ContextLimit.of(MessageNode("r", "system", "", "r", metadata = metadata)))
        assertEquals(mapOf("title" to "Chat"), ContextLimit.writeInto(null, metadata))
        // A JSON round trip may hand the number back as a Long.
        assertEquals(4096, ContextLimit.of(MessageNode("r", "system", "", "r", metadata = mapOf("contextSize" to 4096L))))
    }
}

package com.hatsyrei.maidnative.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PromptPresetsTest {

    private val pirate = PromptPreset("a", "Pirate", "Talk like a pirate.")
    private val terse = PromptPreset("b", "Terse", "Answer in one line.")

    @Test
    fun `saving a new name appends a trimmed preset`() {
        val result = PromptPresets.upsert(listOf(pirate), null, "  Coder ", " Write Kotlin. \n", newId = { "c" })
        assertEquals(listOf(pirate, PromptPreset("c", "Coder", "Write Kotlin.")), result)
    }

    @Test
    fun `saving under a taken name overwrites that preset in place`() {
        val result = PromptPresets.upsert(listOf(pirate, terse), null, "pirate", "Arr.", newId = { "c" })
        assertEquals(listOf(PromptPreset("a", "pirate", "Arr."), terse), result)
    }

    @Test
    fun `editing into another preset's name drops that other preset`() {
        val result = PromptPresets.upsert(listOf(pirate, terse), "b", "PIRATE", "Arr.")
        assertEquals(listOf(PromptPreset("b", "PIRATE", "Arr.")), result)
    }

    @Test
    fun `editing a preset that was deleted meanwhile saves it as new`() {
        val result = PromptPresets.upsert(listOf(pirate), "gone", "Terse", "One line.", newId = { "c" })
        assertEquals(listOf(pirate, PromptPreset("c", "Terse", "One line.")), result)
    }

    @Test
    fun `round trips through json and skips malformed entries`() {
        val encoded = PromptPresets.encode(listOf(pirate, terse))
        assertEquals(listOf(pirate, terse), PromptPresets.decode(encoded))
        assertEquals(listOf(pirate), PromptPresets.decode("""[{"name":"x"},${PromptPresets.encode(listOf(pirate)).trim('[', ']')}]"""))
        assertEquals(emptyList<PromptPreset>(), PromptPresets.decode("not json"))
    }

    @Test
    fun `saved check ignores surrounding whitespace`() {
        assertTrue(PromptPresets.isSaved(listOf(pirate), "\nTalk like a pirate.  "))
        assertFalse(PromptPresets.isSaved(listOf(pirate), "Talk like a parrot."))
    }

    @Test
    fun `suggested name is the first line, shortened`() {
        assertEquals("You are Maid.", PromptPresets.suggestName("  You are Maid.\nBe kind."))
        assertEquals("a".repeat(32) + "…", PromptPresets.suggestName("a".repeat(50)))
    }
}

package com.hatsyrei.maidnative.ui.settings

import androidx.compose.foundation.ScrollState
import androidx.compose.runtime.mutableStateListOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.asCoroutineDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.util.concurrent.Executor

class LevelReorderTest {

    private val drafts = mutableStateListOf(*listOf("low", "medium", "high", "xhigh").mapIndexed(::LevelDraft).toTypedArray())

    // Slides never animate here: only what the drag and drop decide synchronously is checked.
    private val reorder = LevelReorder(drafts, ScrollState(0), CoroutineScope(Executor { }.asCoroutineDispatcher())).apply {
        step = 100f
        viewport = 1_000f
    }

    private fun order() = drafts.map { it.text }

    @Test
    fun `a row dropped past half a step lands in the nearest slot`() {
        reorder.start(1)
        reorder.drag(160f)
        assertEquals(listOf("low", "medium", "high", "xhigh"), order())
        reorder.drop()
        assertEquals(listOf("low", "high", "xhigh", "medium"), order())
        // Left 40px short of its new slot, from where it settles.
        assertEquals(-40f, reorder.translation(1), 0.01f)
    }

    @Test
    fun `a drag past either end stops at that end`() {
        reorder.start(2)
        reorder.drag(-1_000f)
        reorder.drop()
        assertEquals(listOf("high", "low", "medium", "xhigh"), order())
    }

    @Test
    fun `accessibility moves go one place and refuse to leave the list`() {
        assertFalse(reorder.move(0, -1))
        reorder.move(3, -1)
        assertEquals(listOf("low", "medium", "xhigh", "high"), order())
    }
}

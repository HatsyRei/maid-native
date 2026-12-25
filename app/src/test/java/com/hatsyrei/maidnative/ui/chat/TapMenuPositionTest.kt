package com.hatsyrei.maidnative.ui.chat

import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import org.junit.Assert.assertEquals
import org.junit.Test

class TapMenuPositionTest {

    @Test
    fun aClosingMenuDoesNotFollowItsItem() {
        val provider = TapMenuPositionProvider(IntOffset(100, 10))
        fun at(top: Int) = provider.calculatePosition(
            IntRect(0, top, 400, top + 40), IntSize(400, 1000), LayoutDirection.Ltr, IntSize(100, 100),
        )

        assertEquals(IntOffset(50, 460), at(500))
        assertEquals(IntOffset(50, 560), at(600))
        provider.closing = true
        assertEquals(IntOffset(50, 560), at(200))
        provider.closing = false
        assertEquals(IntOffset(50, 160), at(200))
    }
}

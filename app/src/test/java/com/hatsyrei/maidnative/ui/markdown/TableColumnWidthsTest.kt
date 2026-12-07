package com.hatsyrei.maidnative.ui.markdown

import org.junit.Assert.assertArrayEquals
import org.junit.Test

class TableColumnWidthsTest {

    @Test
    fun `columns that fit keep their single-line width`() {
        assertArrayEquals(
            intArrayOf(20, 80, 120),
            tableColumnWidths(intArrayOf(20, 50, 120), intArrayOf(20, 80, 120), available = 300, cap = 200),
        )
    }

    @Test
    fun `slack is shared in proportion to how much each column wants to grow`() {
        // Minimums 20 + 50 = 70 leave 30 of 100; only the second column wants more (50 → 110).
        assertArrayEquals(
            intArrayOf(20, 80),
            tableColumnWidths(intArrayOf(20, 50), intArrayOf(20, 110), available = 100, cap = 200),
        )
    }

    @Test
    fun `overflowing tables use readable widths capped for long words`() {
        // The 500-wide unbreakable word is capped; the prose column keeps its line up to the cap.
        assertArrayEquals(
            intArrayOf(200, 200, 30),
            tableColumnWidths(intArrayOf(500, 40, 30), intArrayOf(500, 900, 30), available = 250, cap = 200),
        )
    }
}

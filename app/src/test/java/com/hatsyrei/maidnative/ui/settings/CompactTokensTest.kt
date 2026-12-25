package com.hatsyrei.maidnative.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class CompactTokensTest {

    @Test
    fun decimalUnits() {
        assertEquals("1M", compactTokens(1_000_000))
        assertEquals("1024k", compactTokens(1_024_000))
        assertEquals("512k", compactTokens(512_000))
        assertEquals("256k", compactTokens(256_000))
        assertEquals("128k", compactTokens(128_000))
        assertEquals("131k", compactTokens(131_000))
        assertEquals("131k", compactTokens(131_072))
        assertEquals("1049k", compactTokens(1_048_576))
        assertEquals("999", compactTokens(999))
    }
}

package com.hatsyrei.maidnative.data.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ErrorDetailTest {

    private fun detail(body: String?) = HttpStatusException.detailOf(body)

    @Test
    fun `the OpenAI shape gives its message as worded`() {
        val body = """{"error":{"code":400,"message":"request (3013 tokens) exceeds the available context size """ +
            """(2048 tokens), try increasing it","type":"exceed_context_size_error","n_prompt_tokens":3013,"n_ctx":2048}}"""
        assertEquals(
            "request (3013 tokens) exceeds the available context size (2048 tokens), try increasing it",
            detail(body),
        )
    }

    @Test
    fun `other shapes and plain text are read too`() {
        assertEquals("model not found", detail("""{"error":"model not found"}"""))
        assertEquals("Prompt too long", detail("""{"detail":"Prompt too long"}"""))
        assertEquals("bad request", detail("  bad\n  request "))
    }

    @Test
    fun `an HTML page or an empty body gives nothing`() {
        assertNull(detail("<html><body>502 Bad Gateway</body></html>"))
        assertNull(detail("  "))
        assertNull(detail(null))
        assertNull(detail("""{"error":{"code":500}}"""))
    }

    @Test
    fun `a long reason is capped`() {
        assertEquals(500, detail("x".repeat(2000))!!.length)
    }
}

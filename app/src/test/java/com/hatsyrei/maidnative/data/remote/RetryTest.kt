package com.hatsyrei.maidnative.data.remote

import okhttp3.Headers.Companion.headersOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.FileNotFoundException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.security.cert.CertificateException
import javax.net.ssl.SSLHandshakeException
import kotlin.random.Random

class RetryTest {

    @Test
    fun `transient failures are retried`() {
        listOf(408, 409, 429, 500, 502, 503).forEach {
            assertTrue("HTTP $it", Retry.isRetryable(HttpStatusException(it)))
        }
        assertTrue(Retry.isRetryable(ConnectException("refused")))
        assertTrue(Retry.isRetryable(SocketTimeoutException()))
        assertTrue(Retry.isRetryable(SSLHandshakeException("reset")))
    }

    @Test
    fun `failures that repeat themselves are not`() {
        listOf(400, 401, 403, 404, 422).forEach {
            assertFalse("HTTP $it", Retry.isRetryable(HttpStatusException(it)))
        }
        assertFalse(Retry.isRetryable(FileNotFoundException()))
        assertFalse(Retry.isRetryable(SSLHandshakeException("bad cert").apply { initCause(CertificateException()) }))
        assertFalse(Retry.isRetryable(IllegalStateException()))
    }

    private val noJitter = object : Random() {
        override fun nextBits(bitCount: Int) = 0
    }

    @Test
    fun `backoff doubles up to a cap, with jitter only shortening it`() {
        val failure = HttpStatusException(503)
        assertEquals(listOf(500L, 1000L, 2000L, 4000L, 8000L, 8000L), (1..6).map { Retry.delayMs(it, failure, random = noJitter) })
        repeat(50) {
            val wait = Retry.delayMs(1, failure)
            assertTrue(wait in 375L..500L)
        }
    }

    @Test
    fun `custom waits shape the backoff`() {
        val failure = ConnectException()
        val custom = Retry.Policy(retries = 3, firstWaitMs = 2_000, maxWaitMs = 4_000)
        assertEquals(listOf(2000L, 4000L, 4000L), (1..3).map { Retry.delayMs(it, failure, custom, noJitter) })
        // A cap below the first wait never shortens it.
        val inverted = Retry.Policy(retries = 2, firstWaitMs = 5_000, maxWaitMs = 1_000)
        assertEquals(5000L, Retry.delayMs(2, failure, inverted, noJitter))
        // Fixed waits the first wait every time, without jitter.
        val fixed = Retry.Policy(retries = 3, firstWaitMs = 3_000, fixed = true)
        assertEquals(listOf(3000L, 3000L, 3000L), (1..3).map { Retry.delayMs(it, failure, fixed) })
    }

    @Test
    fun `a reasonable Retry-After wins over the backoff`() {
        assertEquals(3000L, Retry.delayMs(1, HttpStatusException(429, retryAfterMs = 3000)))
        val fixed = Retry.Policy(retries = 1, firstWaitMs = 10_000, fixed = true)
        assertEquals(3000L, Retry.delayMs(1, HttpStatusException(429, retryAfterMs = 3000), fixed))
        assertEquals(0L, Retry.delayMs(4, HttpStatusException(429, retryAfterMs = 0)))
        // Asked to wait an hour: not something to sit through behind a spinner.
        val wait = Retry.delayMs(1, HttpStatusException(429, retryAfterMs = 3_600_000))
        assertTrue(wait <= 500L)
    }

    @Test
    fun `Retry-After is read in all its spellings`() {
        assertEquals(1500L, HttpStatusException.retryAfterOf(headersOf("retry-after-ms", "1500")))
        assertEquals(2000L, HttpStatusException.retryAfterOf(headersOf("Retry-After", "2")))
        val now = 1_700_000_000_000L
        assertEquals(
            5000L,
            HttpStatusException.retryAfterOf(headersOf("Retry-After", "Tue, 14 Nov 2023 22:13:25 GMT"), now),
        )
        assertNull(HttpStatusException.retryAfterOf(headersOf()))
        assertNull(HttpStatusException.retryAfterOf(headersOf("Retry-After", "soon")))
    }
}

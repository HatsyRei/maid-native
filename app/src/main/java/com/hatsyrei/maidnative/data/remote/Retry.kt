package com.hatsyrei.maidnative.data.remote

import java.io.FileNotFoundException
import java.io.IOException
import java.net.UnknownServiceException
import java.security.cert.CertificateException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

/**
 * When a failed request is worth sending again, and how long to wait first.
 * Modelled on the OpenAI SDKs the original app relied on: connection failures,
 * timeouts, 408/409/429 and 5xx are retried with exponential backoff, and a
 * server that says when to come back is taken at its word.
 */
object Retry {
    const val MAX = 5

    /** Stops offered for [Policy.firstWaitMs] and [Policy.maxWaitMs]. */
    val FIRST_WAITS = listOf(250L, 500L, 1_000L, 2_000L, 3_000L, 5_000L, 10_000L)
    val MAX_WAITS = listOf(1_000L, 2_000L, 4_000L, 8_000L, 15_000L, 30_000L, 60_000L)

    const val DEFAULT_FIRST_WAIT_MS = 500L
    const val DEFAULT_MAX_WAIT_MS = 8_000L

    /** A Retry-After longer than this is treated as a refusal, not an invitation to wait. */
    private const val MAX_RETRY_AFTER_MS = 60_000L

    /**
     * [retries] 0 turns retrying off. A null wait uses its default; [fixed]
     * waits [firstWaitMs] every time instead of doubling up to [maxWaitMs].
     */
    data class Policy(
        val retries: Int = 0,
        val firstWaitMs: Long? = null,
        val maxWaitMs: Long? = null,
        val fixed: Boolean = false,
    ) {
        val firstWait: Long get() = firstWaitMs ?: DEFAULT_FIRST_WAIT_MS
        val maxWait: Long get() = maxWaitMs ?: DEFAULT_MAX_WAIT_MS

        /** The stored values brought back within what the dialog offers. */
        fun normalized() = copy(
            retries = retries.coerceIn(0, MAX),
            firstWaitMs = firstWaitMs?.coerceIn(FIRST_WAITS.first(), FIRST_WAITS.last()),
            maxWaitMs = maxWaitMs?.coerceIn(MAX_WAITS.first(), MAX_WAITS.last()),
        )
    }

    fun isRetryable(t: Throwable): Boolean = when (t) {
        is HttpStatusException -> t.code.let { it == null || it == 408 || it == 409 || it == 429 || it >= 500 }
        // Problems with the attachments being read, the cleartext policy, or the
        // server's certificate fail the same way every time.
        is FileNotFoundException, is UnknownServiceException, is SSLPeerUnverifiedException -> false
        is SSLHandshakeException -> t.cause !is CertificateException
        is IOException -> true
        else -> false
    }

    /** Wait before retry number [retry] (1-based) after [failure]. */
    fun delayMs(
        retry: Int,
        failure: Throwable,
        policy: Policy = Policy(),
        random: Random = Random.Default,
    ): Long {
        val retryAfter = (failure as? HttpStatusException)?.retryAfterMs
        if (retryAfter != null && retryAfter in 0..MAX_RETRY_AFTER_MS) return retryAfter
        if (policy.fixed) return policy.firstWait
        // A cap set below the first wait would otherwise shorten it.
        val cap = max(policy.maxWait, policy.firstWait)
        val backoff = min(policy.firstWait shl (retry - 1).coerceIn(0, 10), cap)
        // Up to 25% shaved off, so clients that failed together don't all come back together.
        return (backoff * (1 - random.nextDouble() * 0.25)).toLong()
    }
}

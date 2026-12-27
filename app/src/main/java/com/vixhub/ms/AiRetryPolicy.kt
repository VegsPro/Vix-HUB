package com.vixhub.ms

import java.io.IOException
import java.net.SocketTimeoutException

/**
 * Bounded retry policy for transient provider/network failures.
 * Authentication, invalid-model and malformed-request errors are deliberately not retried.
 */
internal object AiRetryPolicy {
    const val MAX_ATTEMPTS = 3

    fun shouldRetry(error: Throwable): Boolean {
        var current: Throwable? = error
        while (current != null) {
            if (current is SocketTimeoutException) return true
            if (current is IOException) return true
            val message = current.message.orEmpty().lowercase()
            if (
                "timeout" in message ||
                "timed out" in message ||
                "http 408" in message ||
                "http 425" in message ||
                "http 429" in message ||
                Regex("http 5\\d\\d").containsMatchIn(message)
            ) return true
            current = current.cause
        }
        return false
    }

    fun delayMillis(attempt: Int, error: Throwable): Long {
        val message = error.message.orEmpty().lowercase()
        return if ("http 429" in message) {
            (20_000L * attempt.coerceAtLeast(1)).coerceAtMost(60_000L)
        } else {
            (3_000L * (1L shl (attempt - 1).coerceIn(0, 3))).coerceAtMost(24_000L)
        }
    }
}

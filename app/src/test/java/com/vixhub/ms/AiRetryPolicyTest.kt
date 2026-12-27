package com.vixhub.ms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.SocketTimeoutException

class AiRetryPolicyTest {
    @Test
    fun retriesTimeoutsAndTransientHttpErrors() {
        assertTrue(AiRetryPolicy.shouldRetry(SocketTimeoutException("timeout")))
        assertTrue(AiRetryPolicy.shouldRetry(IllegalStateException("HTTP 429: rate limit")))
        assertTrue(AiRetryPolicy.shouldRetry(IllegalStateException("HTTP 503: unavailable")))
        assertTrue(AiRetryPolicy.shouldRetry(IllegalStateException("request timed out")))
    }

    @Test
    fun doesNotRetryPermanentRequestErrors() {
        assertFalse(AiRetryPolicy.shouldRetry(IllegalStateException("HTTP 401: unauthorized")))
        assertFalse(AiRetryPolicy.shouldRetry(IllegalStateException("HTTP 404: model not found")))
        assertFalse(AiRetryPolicy.shouldRetry(IllegalArgumentException("Не указана модель")))
    }

    @Test
    fun rateLimitUsesLongerBackoffThanNetworkTimeout() {
        assertEquals(20_000L, AiRetryPolicy.delayMillis(1, IllegalStateException("HTTP 429")))
        assertEquals(6_000L, AiRetryPolicy.delayMillis(2, SocketTimeoutException("timeout")))
    }
}

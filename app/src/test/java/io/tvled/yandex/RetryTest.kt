package io.tvled.yandex

import org.junit.Assert.assertEquals
import org.junit.Test

class RetryTest {
    private fun err(code: Int, retryAfterMs: Long? = null) = YandexIot.HttpError(code, "HTTP $code", retryAfterMs)

    @Test fun ordinaryErrorsRetrySoon() {
        assertEquals(1_000, err(400).retryDelayMs(1))
        assertEquals(4_000, err(400).retryDelayMs(3))
        assertEquals(15_000, err(400).retryDelayMs(10))
    }

    @Test fun busyWaitsLonger() {
        assertEquals(5_000, err(429).retryDelayMs(1))
        assertEquals(20_000, err(503).retryDelayMs(3))
        assertEquals(60_000, err(429).retryDelayMs(10))
    }

    @Test fun retryAfterWins() {
        assertEquals(30_000, err(429, 30_000).retryDelayMs(1))
        assertEquals(120_000, err(429, 3_600_000).retryDelayMs(1))
    }
}

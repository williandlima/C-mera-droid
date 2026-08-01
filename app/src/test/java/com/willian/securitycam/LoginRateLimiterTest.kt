package com.willian.securitycam

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LoginRateLimiterTest {

    @Test
    fun `stays unlocked below max attempts`() {
        val limiter = LoginRateLimiter(maxAttempts = 5, windowMs = 60_000L, lockoutMs = 30_000L) { 0L }
        repeat(4) { limiter.recordFailure("1.2.3.4") }
        assertFalse(limiter.isLocked("1.2.3.4"))
    }

    @Test
    fun `locks after reaching max attempts`() {
        val limiter = LoginRateLimiter(maxAttempts = 5, windowMs = 60_000L, lockoutMs = 30_000L) { 0L }
        repeat(5) { limiter.recordFailure("1.2.3.4") }
        assertTrue(limiter.isLocked("1.2.3.4"))
    }

    @Test
    fun `still locked just before lockout expires`() {
        var now = 0L
        val limiter = LoginRateLimiter(maxAttempts = 5, windowMs = 60_000L, lockoutMs = 30_000L) { now }
        repeat(5) { limiter.recordFailure("1.2.3.4") }
        now = 29_999L
        assertTrue(limiter.isLocked("1.2.3.4"))
    }

    @Test
    fun `unlocked just after lockout expires`() {
        var now = 0L
        val limiter = LoginRateLimiter(maxAttempts = 5, windowMs = 60_000L, lockoutMs = 30_000L) { now }
        repeat(5) { limiter.recordFailure("1.2.3.4") }
        now = 30_001L
        assertFalse(limiter.isLocked("1.2.3.4"))
    }

    @Test
    fun `recordSuccess resets the failure counter`() {
        val limiter = LoginRateLimiter(maxAttempts = 5, windowMs = 60_000L, lockoutMs = 30_000L) { 0L }
        repeat(4) { limiter.recordFailure("1.2.3.4") }
        limiter.recordSuccess("1.2.3.4")
        repeat(4) { limiter.recordFailure("1.2.3.4") }
        assertFalse(limiter.isLocked("1.2.3.4"))
    }

    @Test
    fun `failures outside the sliding window do not accumulate`() {
        var now = 0L
        val limiter = LoginRateLimiter(maxAttempts = 5, windowMs = 60_000L, lockoutMs = 30_000L) { now }
        repeat(4) { limiter.recordFailure("1.2.3.4") }

        now = 70_000L
        limiter.recordFailure("1.2.3.4")
        assertFalse(limiter.isLocked("1.2.3.4"))
    }

    @Test
    fun `different clients are tracked independently`() {
        val limiter = LoginRateLimiter(maxAttempts = 5, windowMs = 60_000L, lockoutMs = 30_000L) { 0L }
        repeat(5) { limiter.recordFailure("1.2.3.4") }
        assertTrue(limiter.isLocked("1.2.3.4"))
        assertFalse(limiter.isLocked("5.6.7.8"))
    }
}

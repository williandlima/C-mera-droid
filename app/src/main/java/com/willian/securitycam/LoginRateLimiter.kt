package com.willian.securitycam

/**
 * Limita tentativas de login por cliente (IP) para dificultar força bruta no
 * servidor HTTP. Estado em memória, zera se o serviço reiniciar — troca aceita
 * para não trazer dependência externa num app de câmera doméstica.
 */
class LoginRateLimiter(
    private val maxAttempts: Int = 5,
    private val windowMs: Long = 60_000L,
    private val lockoutMs: Long = 30_000L,
    private val clock: () -> Long = System::currentTimeMillis
) {

    private data class State(var failCount: Int, var windowStart: Long, var lockedUntil: Long)

    private val states = mutableMapOf<String, State>()
    private val lock = Any()

    fun isLocked(clientKey: String): Boolean = synchronized(lock) {
        val state = states[clientKey] ?: return false
        state.lockedUntil > clock()
    }

    fun recordFailure(clientKey: String) {
        synchronized(lock) {
            val now = clock()
            val state = states.getOrPut(clientKey) { State(0, now, 0L) }
            if (now - state.windowStart > windowMs) {
                state.failCount = 0
                state.windowStart = now
            }
            state.failCount++
            if (state.failCount >= maxAttempts) {
                state.lockedUntil = now + lockoutMs
                state.failCount = 0
            }
        }
    }

    fun recordSuccess(clientKey: String) {
        synchronized(lock) {
            states.remove(clientKey)
        }
    }
}

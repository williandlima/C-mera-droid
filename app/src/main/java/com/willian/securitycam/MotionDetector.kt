package com.willian.securitycam

/**
 * Decide se uma nova amostra de luminância representa movimento, com base na
 * diferença em relação à amostra anterior e num período de espera entre
 * disparos. Extraído como classe Kotlin pura (sem dependências do Android) para
 * poder ser testado sem instrumentação.
 */
class MotionDetector(
    private val threshold: Double,
    private val cooldownMs: Long,
    private val clock: () -> Long = System::currentTimeMillis
) {

    private var lastLuminance: Double? = null
    private var lastTriggerAt: Long? = null

    /**
     * Retorna true quando uma gravação de movimento deve ser disparada agora.
     */
    fun onNewLuminance(luminance: Double, isCurrentlyRecording: Boolean): Boolean {
        val previous = lastLuminance
        lastLuminance = luminance
        if (previous == null) return false

        val diff = kotlin.math.abs(luminance - previous)
        if (diff <= threshold) return false

        val now = clock()
        val sinceLastTrigger = lastTriggerAt
        if (isCurrentlyRecording || (sinceLastTrigger != null && now - sinceLastTrigger < cooldownMs)) {
            return false
        }

        lastTriggerAt = now
        return true
    }
}

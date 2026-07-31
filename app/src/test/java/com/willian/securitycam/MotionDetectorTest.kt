package com.willian.securitycam

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MotionDetectorTest {

    @Test
    fun `first sample never triggers, there is no baseline yet`() {
        val detector = MotionDetector(threshold = 6.0, cooldownMs = 5_000L) { 0L }
        assertFalse(detector.onNewLuminance(100.0, isCurrentlyRecording = false))
    }

    @Test
    fun `difference at or below threshold does not trigger`() {
        val detector = MotionDetector(threshold = 6.0, cooldownMs = 5_000L) { 0L }
        detector.onNewLuminance(100.0, isCurrentlyRecording = false)
        assertFalse(detector.onNewLuminance(106.0, isCurrentlyRecording = false))
    }

    @Test
    fun `difference above threshold triggers`() {
        val detector = MotionDetector(threshold = 6.0, cooldownMs = 5_000L) { 0L }
        detector.onNewLuminance(100.0, isCurrentlyRecording = false)
        assertTrue(detector.onNewLuminance(110.0, isCurrentlyRecording = false))
    }

    @Test
    fun `second trigger within cooldown is suppressed`() {
        var now = 0L
        val detector = MotionDetector(threshold = 6.0, cooldownMs = 5_000L) { now }
        detector.onNewLuminance(100.0, isCurrentlyRecording = false)
        assertTrue(detector.onNewLuminance(110.0, isCurrentlyRecording = false))

        now = 2_000L
        assertFalse(detector.onNewLuminance(120.0, isCurrentlyRecording = false))
    }

    @Test
    fun `new trigger allowed after cooldown elapses`() {
        var now = 0L
        val detector = MotionDetector(threshold = 6.0, cooldownMs = 5_000L) { now }
        detector.onNewLuminance(100.0, isCurrentlyRecording = false)
        assertTrue(detector.onNewLuminance(110.0, isCurrentlyRecording = false))

        now = 6_000L
        assertTrue(detector.onNewLuminance(120.0, isCurrentlyRecording = false))
    }

    @Test
    fun `already recording suppresses even a large difference`() {
        val detector = MotionDetector(threshold = 6.0, cooldownMs = 5_000L) { 0L }
        detector.onNewLuminance(100.0, isCurrentlyRecording = false)
        assertFalse(detector.onNewLuminance(200.0, isCurrentlyRecording = true))
    }
}

package com.willian.securitycam

/**
 * Guarda o último frame JPEG capturado e permite que múltiplos clientes MJPEG
 * aguardem (bloqueando) pelo próximo frame sem precisar de polling.
 */
class FrameHolder {

    private val lock = Object()
    private var frame: ByteArray? = null
    private var version = 0L

    fun updateFrame(jpeg: ByteArray) {
        synchronized(lock) {
            frame = jpeg
            version++
            lock.notifyAll()
        }
    }

    fun currentVersion(): Long = synchronized(lock) { version }

    /**
     * Bloqueia até existir um frame mais novo que [sinceVersion] ou até o timeout.
     * Retorna null em caso de timeout (o chamador deve tentar de novo).
     */
    fun awaitNewerFrame(sinceVersion: Long, timeoutMs: Long = 2000L): FrameSnapshot? {
        synchronized(lock) {
            if (version == sinceVersion) {
                lock.wait(timeoutMs)
            }
            val currentFrame = frame
            if (currentFrame == null || version == sinceVersion) {
                return null
            }
            return FrameSnapshot(currentFrame, version)
        }
    }

    data class FrameSnapshot(val jpeg: ByteArray, val version: Long)
}

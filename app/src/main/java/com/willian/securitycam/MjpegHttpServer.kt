package com.willian.securitycam

import android.util.Base64
import fi.iki.elonen.NanoHTTPD
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Servidor HTTP que serve:
 *  - "/"      página HTML com o vídeo ao vivo (protegida por senha)
 *  - "/video" stream MJPEG bruto (multipart/x-mixed-replace)
 *
 * Autenticação via HTTP Basic Auth: o navegador pede usuário/senha através da
 * própria caixa de diálogo nativa antes de liberar qualquer conteúdo.
 */
class MjpegHttpServer(
    port: Int,
    private val username: String,
    private val password: String,
    private val frameHolder: FrameHolder
) : NanoHTTPD(port) {

    companion object {
        private const val BOUNDARY = "securitycamboundary"
        private const val PIPE_BUFFER_SIZE = 1 * 1024 * 1024
        private const val MAX_CONCURRENT_VIEWERS = 3
    }

    private val rateLimiter = LoginRateLimiter()
    private val activeViewers = AtomicInteger(0)

    override fun serve(session: IHTTPSession): Response {
        val clientIp = session.remoteIpAddress ?: "unknown"

        if (rateLimiter.isLocked(clientIp)) {
            return newFixedLengthResponse(
                Response.Status.TOO_MANY_REQUESTS,
                MIME_PLAINTEXT,
                "Muitas tentativas. Tente novamente em instantes."
            )
        }

        if (!isAuthorized(session)) {
            rateLimiter.recordFailure(clientIp)
            val response = newFixedLengthResponse(
                Response.Status.UNAUTHORIZED,
                MIME_PLAINTEXT,
                "Usuário ou senha inválidos"
            )
            response.addHeader("WWW-Authenticate", "Basic realm=\"Security Cam\"")
            return response
        }
        rateLimiter.recordSuccess(clientIp)

        return when (session.uri) {
            "/video" -> serveMjpegStream()
            else -> serveIndexPage()
        }
    }

    private fun isAuthorized(session: IHTTPSession): Boolean {
        val header = session.headers["authorization"] ?: return false
        if (!header.startsWith("Basic ", ignoreCase = true)) return false

        val decoded = try {
            String(Base64.decode(header.substring(6), Base64.DEFAULT), Charsets.UTF_8)
        } catch (e: IllegalArgumentException) {
            return false
        }

        val separatorIndex = decoded.indexOf(':')
        if (separatorIndex < 0) return false

        val user = decoded.substring(0, separatorIndex)
        val pass = decoded.substring(separatorIndex + 1)
        return CredentialMatcher.matches(user, pass, username, password)
    }

    private fun serveIndexPage(): Response {
        val html = """
            <!DOCTYPE html>
            <html lang="pt-BR">
            <head>
                <meta charset="UTF-8">
                <meta name="viewport" content="width=device-width, initial-scale=1">
                <title>Security Cam</title>
                <style>
                    * { box-sizing: border-box; }
                    html, body {
                        margin: 0;
                        height: 100%;
                        background: #0b0d10;
                        font-family: -apple-system, Roboto, Arial, sans-serif;
                    }
                    .bar {
                        display: flex;
                        align-items: center;
                        justify-content: space-between;
                        padding: 10px 16px;
                        background: #14171c;
                        color: #eee;
                    }
                    .bar .dot {
                        display: inline-block;
                        width: 10px;
                        height: 10px;
                        border-radius: 50%;
                        background: #e33;
                        margin-right: 8px;
                        animation: blink 1.5s infinite;
                    }
                    @keyframes blink { 50% { opacity: 0.25; } }
                    .stage {
                        height: calc(100% - 46px);
                        display: flex;
                        align-items: center;
                        justify-content: center;
                        overflow: hidden;
                    }
                    .stage img {
                        max-width: 100%;
                        max-height: 100%;
                    }
                </style>
            </head>
            <body>
                <div class="bar">
                    <span><span class="dot"></span>Security Cam — ao vivo</span>
                </div>
                <div class="stage">
                    <img src="/video" alt="stream ao vivo da câmera">
                </div>
            </body>
            </html>
        """.trimIndent()
        return newFixedLengthResponse(Response.Status.OK, "text/html; charset=utf-8", html)
    }

    private fun serveMjpegStream(): Response {
        if (activeViewers.get() >= MAX_CONCURRENT_VIEWERS) {
            return newFixedLengthResponse(
                Response.Status.SERVICE_UNAVAILABLE,
                MIME_PLAINTEXT,
                "Muitos visualizadores conectados no momento"
            )
        }
        activeViewers.incrementAndGet()

        val pipedOutput = PipedOutputStream()
        val pipedInput = PipedInputStream(pipedOutput, PIPE_BUFFER_SIZE)
        val running = AtomicBoolean(true)

        val writer = Thread {
            var lastVersion = frameHolder.currentVersion()
            try {
                while (running.get()) {
                    val snapshot = frameHolder.awaitNewerFrame(lastVersion) ?: continue
                    lastVersion = snapshot.version

                    val header = "--$BOUNDARY\r\n" +
                        "Content-Type: image/jpeg\r\n" +
                        "Content-Length: ${snapshot.jpeg.size}\r\n\r\n"
                    pipedOutput.write(header.toByteArray(Charsets.US_ASCII))
                    pipedOutput.write(snapshot.jpeg)
                    pipedOutput.write("\r\n".toByteArray(Charsets.US_ASCII))
                    pipedOutput.flush()
                }
            } catch (e: Exception) {
                // Cliente desconectou ou pipe fechado; encerra a thread normalmente.
            } finally {
                running.set(false)
                activeViewers.decrementAndGet()
                try {
                    pipedOutput.close()
                } catch (e: Exception) {
                    // ignora erro ao fechar
                }
            }
        }
        writer.isDaemon = true
        writer.name = "mjpeg-writer"
        writer.start()

        val response = newChunkedResponse(
            Response.Status.OK,
            "multipart/x-mixed-replace; boundary=$BOUNDARY",
            pipedInput
        )
        response.addHeader("Cache-Control", "no-cache, private")
        response.addHeader("Pragma", "no-cache")
        response.addHeader("Connection", "close")
        return response
    }
}

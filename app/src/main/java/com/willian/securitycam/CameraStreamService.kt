package com.willian.securitycam

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.YuvImage
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.provider.MediaStore
import android.util.Log
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import fi.iki.elonen.NanoHTTPD
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Foreground service que mantém a câmera sempre ativa (mesmo com a tela apagada),
 * transmite o stream MJPEG via [MjpegHttpServer] e grava clipes automaticamente
 * quando detecta movimento.
 */
class CameraStreamService : LifecycleService() {

    companion object {
        private const val TAG = "CameraStreamService"

        private const val NOTIFICATION_CHANNEL_ID = "security_cam_channel"
        private const val NOTIFICATION_ID = 1001

        private const val RECORDING_DURATION_MS = 15_000L
        private const val MOTION_COOLDOWN_MS = 5_000L

        @Volatile
        var isRunning: Boolean = false
            private set

        @Volatile
        var lastServerError: String? = null
            private set
    }

    private lateinit var cameraExecutor: ExecutorService
    private val mainHandler = Handler(Looper.getMainLooper())

    private lateinit var activeConfig: SecurityCamPrefs.Config
    private lateinit var motionDetector: MotionDetector

    private var cameraProvider: ProcessCameraProvider? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var activeRecording: Recording? = null
    @Volatile private var isRecording = false

    private var httpServer: MjpegHttpServer? = null
    private val frameHolder = FrameHolder()

    private var wakeLock: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        cameraExecutor = Executors.newSingleThreadExecutor()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)

        val prefs = SecurityCamPrefs.getInstance(this)
        if (!prefs.hasValidCredentials()) {
            Log.e(TAG, "Sem credenciais configuradas, encerrando serviço")
            stopSelf()
            return START_NOT_STICKY
        }

        activeConfig = prefs.loadConfig()
        motionDetector = MotionDetector(activeConfig.motionThreshold, MOTION_COOLDOWN_MS)

        startForegroundWithNotification()
        acquireWakeLock()
        startHttpServer(activeConfig.port, activeConfig.username, activeConfig.password)
        startCamera()
        cameraExecutor.execute { ClipRetentionManager(contentResolver).enforceRetention() }

        isRunning = true
        return START_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        isRunning = false
        activeRecording?.stop()
        activeRecording = null
        cameraProvider?.unbindAll()
        cameraExecutor.shutdown()
        httpServer?.stop()
        httpServer = null
        releaseWakeLock()
    }

    override fun onBind(intent: Intent): IBinder? {
        super.onBind(intent)
        return null
    }

    // ---------- Notificação / foreground ----------

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            NOTIFICATION_CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notification_channel_description)
        }
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(channel)
    }

    private fun startForegroundWithNotification() {
        val notification: Notification = NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(getString(R.string.notification_text))
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setOngoing(true)
            .build()

        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
    }

    // ---------- Wake lock ----------
    // PARTIAL_WAKE_LOCK mantém a CPU ligada com a tela apagada, sem manter a tela acesa.

    private fun acquireWakeLock() {
        releaseWakeLock()
        val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = powerManager.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "SecurityCam::CameraWakeLock"
        ).apply {
            setReferenceCounted(false)
            acquire()
        }
    }

    private fun releaseWakeLock() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
    }

    // ---------- Servidor HTTP ----------

    private fun startHttpServer(port: Int, username: String, password: String) {
        httpServer?.stop()
        httpServer = null
        try {
            httpServer = MjpegHttpServer(port, username, password, frameHolder).apply {
                start(NanoHTTPD.SOCKET_READ_TIMEOUT, false)
            }
            lastServerError = null
        } catch (e: IOException) {
            val message = "Não foi possível iniciar o servidor HTTP na porta $port"
            Log.e(TAG, message, e)
            lastServerError = message
        }
    }

    // ---------- CameraX ----------

    private fun startCamera() {
        val providerFuture = ProcessCameraProvider.getInstance(this)
        providerFuture.addListener({
            val provider = providerFuture.get()
            cameraProvider = provider
            bindUseCases(provider)
        }, ContextCompat.getMainExecutor(this))
    }

    private fun bindUseCases(provider: ProcessCameraProvider) {
        provider.unbindAll()

        val analysis = ImageAnalysis.Builder()
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .build()
            .also {
                it.setAnalyzer(cameraExecutor) { imageProxy -> analyzeFrame(imageProxy) }
            }

        val quality = if (activeConfig.videoQuality == "HD") Quality.HD else Quality.SD
        val recorder = Recorder.Builder()
            .setQualitySelector(QualitySelector.from(quality))
            .build()
        val newVideoCapture = VideoCapture.withOutput(recorder)

        try {
            provider.bindToLifecycle(
                this,
                CameraSelector.DEFAULT_BACK_CAMERA,
                analysis,
                newVideoCapture
            )
            videoCapture = newVideoCapture
        } catch (e: Exception) {
            Log.e(TAG, "Falha ao vincular casos de uso da câmera", e)
        }
    }

    private fun analyzeFrame(imageProxy: ImageProxy) {
        try {
            val nv21 = yuv420ToNv21(imageProxy)
            val luminance = averageLuminance(nv21, imageProxy.width, imageProxy.height)
            val jpeg = nv21ToJpeg(
                nv21,
                imageProxy.width,
                imageProxy.height,
                imageProxy.imageInfo.rotationDegrees,
                activeConfig.jpegQuality
            )
            frameHolder.updateFrame(jpeg)
            if (motionDetector.onNewLuminance(luminance, isRecording)) {
                mainHandler.post { startRecordingClip() }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Erro ao processar frame", e)
        } finally {
            imageProxy.close()
        }
    }

    // ---------- Gravação de clipes ----------

    private fun startRecordingClip() {
        val capture = videoCapture ?: return
        if (isRecording) return

        val fileName = "SecurityCam_" +
            SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())

        val contentValues = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/SecurityCam")
        }

        val outputOptions = MediaStoreOutputOptions.Builder(
            contentResolver,
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        ).setContentValues(contentValues).build()

        isRecording = true

        val hasAudioPermission = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        var pendingRecording = capture.output.prepareRecording(this, outputOptions)
        if (hasAudioPermission) {
            pendingRecording = pendingRecording.withAudioEnabled()
        }

        activeRecording = pendingRecording.start(ContextCompat.getMainExecutor(this)) { event ->
            if (event is VideoRecordEvent.Finalize) {
                isRecording = false
                if (event.hasError()) {
                    Log.e(TAG, "Erro ao finalizar gravação: ${event.error}")
                } else {
                    Log.i(TAG, "Clipe de movimento salvo: ${event.outputResults.outputUri}")
                    cameraExecutor.execute { ClipRetentionManager(contentResolver).enforceRetention() }
                }
            }
        }

        mainHandler.postDelayed({
            activeRecording?.stop()
            activeRecording = null
        }, RECORDING_DURATION_MS)
    }

    // ---------- Conversão YUV_420_888 -> NV21 -> JPEG ----------

    private fun yuv420ToNv21(image: ImageProxy): ByteArray {
        val width = image.width
        val height = image.height
        val nv21 = ByteArray(width * height * 3 / 2)
        var pos = 0

        val yPlane = image.planes[0]
        val yBuffer = yPlane.buffer
        val yRowStride = yPlane.rowStride
        val yPixelStride = yPlane.pixelStride

        for (row in 0 until height) {
            val rowStart = row * yRowStride
            if (yPixelStride == 1) {
                yBuffer.position(rowStart)
                yBuffer.get(nv21, pos, width)
                pos += width
            } else {
                for (col in 0 until width) {
                    nv21[pos++] = yBuffer.get(rowStart + col * yPixelStride)
                }
            }
        }

        val uPlane = image.planes[1]
        val vPlane = image.planes[2]
        val uBuffer = uPlane.buffer
        val vBuffer = vPlane.buffer
        val uRowStride = uPlane.rowStride
        val uPixelStride = uPlane.pixelStride
        val vRowStride = vPlane.rowStride
        val vPixelStride = vPlane.pixelStride

        val chromaHeight = height / 2
        val chromaWidth = width / 2
        for (row in 0 until chromaHeight) {
            for (col in 0 until chromaWidth) {
                val uIndex = row * uRowStride + col * uPixelStride
                val vIndex = row * vRowStride + col * vPixelStride
                nv21[pos++] = vBuffer.get(vIndex)
                nv21[pos++] = uBuffer.get(uIndex)
            }
        }
        return nv21
    }

    private fun averageLuminance(nv21: ByteArray, width: Int, height: Int): Double {
        val ySize = width * height
        val step = 8
        var sum = 0L
        var count = 0
        var i = 0
        while (i < ySize) {
            sum += (nv21[i].toInt() and 0xFF)
            count++
            i += step
        }
        return if (count == 0) 0.0 else sum.toDouble() / count
    }

    private fun nv21ToJpeg(
        nv21: ByteArray,
        width: Int,
        height: Int,
        rotationDegrees: Int,
        quality: Int
    ): ByteArray {
        val yuvImage = YuvImage(nv21, ImageFormat.NV21, width, height, null)
        val out = ByteArrayOutputStream()
        yuvImage.compressToJpeg(Rect(0, 0, width, height), quality, out)
        val jpegBytes = out.toByteArray()

        if (rotationDegrees == 0) return jpegBytes

        val bitmap = BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size) ?: return jpegBytes
        val matrix = Matrix().apply { postRotate(rotationDegrees.toFloat()) }
        val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        val rotatedOut = ByteArrayOutputStream()
        rotated.compress(Bitmap.CompressFormat.JPEG, quality, rotatedOut)
        if (rotated != bitmap) bitmap.recycle()
        rotated.recycle()
        return rotatedOut.toByteArray()
    }
}

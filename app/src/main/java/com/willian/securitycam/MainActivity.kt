package com.willian.securitycam

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.activity.result.contract.ActivityResultContracts
import com.willian.securitycam.databinding.ActivityMainBinding
import java.net.NetworkInterface
import java.util.Collections

class MainActivity : AppCompatActivity() {

    companion object {
        private const val MOTION_THRESHOLD_MIN = 1.0
        private const val MOTION_THRESHOLD_MAX = 50.0
        private const val JPEG_QUALITY_MIN = 30
        private const val JPEG_QUALITY_MAX = 95
    }

    private lateinit var binding: ActivityMainBinding
    private lateinit var configStore: SecurityCamPrefs

    private val requiredPermissions: Array<String>
        get() = buildList {
            add(Manifest.permission.CAMERA)
            add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }.toTypedArray()

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
            if (results.values.all { it }) {
                startCameraService()
            } else {
                Toast.makeText(this, R.string.error_permissions_required, Toast.LENGTH_LONG).show()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        configStore = SecurityCamPrefs.getInstance(this)
        restoreSavedConfig()

        binding.startStopButton.setOnClickListener {
            if (CameraStreamService.isRunning) {
                stopCameraService()
            } else {
                onStartRequested()
            }
        }

        updateUiState()
    }

    override fun onResume() {
        super.onResume()
        updateUiState()
    }

    private fun restoreSavedConfig() {
        val config = configStore.loadConfig()
        binding.usernameInput.setText(config.username)
        binding.passwordInput.setText(config.password)
        binding.portInput.setText(config.port.toString())
        binding.motionThresholdInput.setText(formatThreshold(config.motionThreshold))
        binding.jpegQualityInput.setText(config.jpegQuality.toString())
        if (config.videoQuality == "HD") {
            binding.qualityHdOption.isChecked = true
        } else {
            binding.qualitySdOption.isChecked = true
        }
    }

    private fun onStartRequested() {
        val username = binding.usernameInput.text?.toString().orEmpty().trim()
        val password = binding.passwordInput.text?.toString().orEmpty()
        val portText = binding.portInput.text?.toString().orEmpty().trim()
        val motionThresholdText = binding.motionThresholdInput.text?.toString().orEmpty().trim()
        val jpegQualityText = binding.jpegQualityInput.text?.toString().orEmpty().trim()

        if (username.isEmpty() || password.isEmpty() || portText.isEmpty() ||
            motionThresholdText.isEmpty() || jpegQualityText.isEmpty()
        ) {
            Toast.makeText(this, R.string.error_fill_fields, Toast.LENGTH_SHORT).show()
            return
        }

        val port = portText.toIntOrNull()
        if (port == null || port !in 1024..65535) {
            Toast.makeText(this, R.string.error_invalid_port, Toast.LENGTH_SHORT).show()
            return
        }

        val motionThreshold = motionThresholdText.toDoubleOrNull()
        if (motionThreshold == null || motionThreshold < MOTION_THRESHOLD_MIN ||
            motionThreshold > MOTION_THRESHOLD_MAX
        ) {
            Toast.makeText(this, R.string.error_invalid_motion_threshold, Toast.LENGTH_SHORT).show()
            return
        }

        val jpegQuality = jpegQualityText.toIntOrNull()
        if (jpegQuality == null || jpegQuality < JPEG_QUALITY_MIN || jpegQuality > JPEG_QUALITY_MAX) {
            Toast.makeText(this, R.string.error_invalid_jpeg_quality, Toast.LENGTH_SHORT).show()
            return
        }

        val videoQuality = if (binding.qualityHdOption.isChecked) "HD" else "SD"

        configStore.saveConfig(
            SecurityCamPrefs.Config(
                username = username,
                password = password,
                port = port,
                motionThreshold = motionThreshold,
                jpegQuality = jpegQuality,
                videoQuality = videoQuality
            )
        )
        configStore.setWasRunning(true)

        if (hasAllPermissions()) {
            startCameraService()
        } else {
            permissionLauncher.launch(requiredPermissions)
        }
    }

    private fun hasAllPermissions(): Boolean = requiredPermissions.all {
        ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
    }

    private fun startCameraService() {
        ContextCompat.startForegroundService(this, Intent(this, CameraStreamService::class.java))
        updateUiState()
    }

    private fun stopCameraService() {
        configStore.setWasRunning(false)
        stopService(Intent(this, CameraStreamService::class.java))
        updateUiState()
    }

    private fun updateUiState() {
        val running = CameraStreamService.isRunning
        binding.startStopButton.setText(
            if (running) R.string.action_stop else R.string.action_start
        )

        val serverError = CameraStreamService.lastServerError
        binding.statusText.text = when {
            running && serverError != null -> getString(R.string.status_server_error, serverError)
            running -> {
                val port = configStore.loadConfig().port
                val ip = localIpAddress()
                if (ip != null) {
                    getString(R.string.status_running, ip, port)
                } else {
                    getString(R.string.status_running_no_ip, port)
                }
            }
            else -> getString(R.string.status_stopped)
        }
    }

    private fun formatThreshold(value: Double): String =
        if (value == value.toLong().toDouble()) value.toLong().toString() else value.toString()

    private fun localIpAddress(): String? {
        return try {
            val interfaces = Collections.list(NetworkInterface.getNetworkInterfaces())
            for (networkInterface in interfaces) {
                val addresses = Collections.list(networkInterface.inetAddresses)
                for (address in addresses) {
                    if (!address.isLoopbackAddress && address.hostAddress?.contains(':') == false) {
                        return address.hostAddress
                    }
                }
            }
            null
        } catch (e: Exception) {
            null
        }
    }
}

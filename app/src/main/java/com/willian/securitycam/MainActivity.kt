package com.willian.securitycam

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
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
        private const val PREFS_NAME = "securitycam_prefs"
        private const val KEY_USERNAME = "username"
        private const val KEY_PASSWORD = "password"
        private const val KEY_PORT = "port"
        private const val DEFAULT_PORT = 8090
    }

    private lateinit var binding: ActivityMainBinding
    private lateinit var prefs: SharedPreferences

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

        prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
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
        binding.usernameInput.setText(prefs.getString(KEY_USERNAME, ""))
        binding.passwordInput.setText(prefs.getString(KEY_PASSWORD, ""))
        binding.portInput.setText(prefs.getInt(KEY_PORT, DEFAULT_PORT).toString())
    }

    private fun onStartRequested() {
        val username = binding.usernameInput.text?.toString().orEmpty().trim()
        val password = binding.passwordInput.text?.toString().orEmpty()
        val portText = binding.portInput.text?.toString().orEmpty().trim()

        if (username.isEmpty() || password.isEmpty() || portText.isEmpty()) {
            Toast.makeText(this, R.string.error_fill_fields, Toast.LENGTH_SHORT).show()
            return
        }

        val port = portText.toIntOrNull()
        if (port == null || port !in 1024..65535) {
            Toast.makeText(this, R.string.error_invalid_port, Toast.LENGTH_SHORT).show()
            return
        }

        prefs.edit()
            .putString(KEY_USERNAME, username)
            .putString(KEY_PASSWORD, password)
            .putInt(KEY_PORT, port)
            .apply()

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
        val username = prefs.getString(KEY_USERNAME, "").orEmpty()
        val password = prefs.getString(KEY_PASSWORD, "").orEmpty()
        val port = prefs.getInt(KEY_PORT, DEFAULT_PORT)

        val intent = Intent(this, CameraStreamService::class.java).apply {
            putExtra(CameraStreamService.EXTRA_USERNAME, username)
            putExtra(CameraStreamService.EXTRA_PASSWORD, password)
            putExtra(CameraStreamService.EXTRA_PORT, port)
        }
        ContextCompat.startForegroundService(this, intent)
        updateUiState()
    }

    private fun stopCameraService() {
        stopService(Intent(this, CameraStreamService::class.java))
        updateUiState()
    }

    private fun updateUiState() {
        val running = CameraStreamService.isRunning
        binding.startStopButton.setText(
            if (running) R.string.action_stop else R.string.action_start
        )

        binding.statusText.text = if (running) {
            val port = prefs.getInt(KEY_PORT, DEFAULT_PORT)
            val ip = localIpAddress()
            if (ip != null) {
                getString(R.string.status_running, ip, port)
            } else {
                getString(R.string.status_running_no_ip, port)
            }
        } else {
            getString(R.string.status_stopped)
        }
    }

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

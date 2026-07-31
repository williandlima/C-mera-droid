package com.willian.securitycam

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * Única fonte de verdade para a configuração do app (credenciais, porta e
 * ajustes de câmera), lida diretamente por [MainActivity], [CameraStreamService]
 * e [BootReceiver]. Guardada em [EncryptedSharedPreferences] para não deixar a
 * senha em texto puro no disco.
 */
class SecurityCamPrefs private constructor(context: Context) {

    data class Config(
        val username: String,
        val password: String,
        val port: Int,
        val motionThreshold: Double,
        val jpegQuality: Int,
        val videoQuality: String
    )

    companion object {
        private const val SECURE_PREFS_NAME = "securitycam_secure_prefs"
        private const val LEGACY_PREFS_NAME = "securitycam_prefs"

        private const val KEY_USERNAME = "username"
        private const val KEY_PASSWORD = "password"
        private const val KEY_PORT = "port"
        private const val KEY_MOTION_THRESHOLD = "motion_threshold"
        private const val KEY_JPEG_QUALITY = "jpeg_quality"
        private const val KEY_VIDEO_QUALITY = "video_quality"
        private const val KEY_WAS_RUNNING = "was_running"

        const val DEFAULT_PORT = 8090
        const val DEFAULT_MOTION_THRESHOLD = 6.0
        const val DEFAULT_JPEG_QUALITY = 70
        const val DEFAULT_VIDEO_QUALITY = "SD"

        @Volatile
        private var instance: SecurityCamPrefs? = null

        fun getInstance(context: Context): SecurityCamPrefs =
            instance ?: synchronized(this) {
                instance ?: SecurityCamPrefs(context.applicationContext).also { instance = it }
            }
    }

    private val prefs: SharedPreferences = createEncryptedPrefs(context)

    init {
        migrateLegacyIfNeeded(context)
    }

    private fun createEncryptedPrefs(context: Context): SharedPreferences {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        return EncryptedSharedPreferences.create(
            context,
            SECURE_PREFS_NAME,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    /**
     * Migração única: o app usava um SharedPreferences comum (texto puro) antes
     * de existir esta classe. Copia os valores uma vez e limpa o arquivo antigo.
     */
    private fun migrateLegacyIfNeeded(context: Context) {
        val alreadyMigrated = prefs.getString(KEY_USERNAME, "").orEmpty().isNotEmpty()
        if (alreadyMigrated) return

        val legacyPrefs = context.getSharedPreferences(LEGACY_PREFS_NAME, Context.MODE_PRIVATE)
        val legacyUsername = legacyPrefs.getString(KEY_USERNAME, "").orEmpty()
        if (legacyUsername.isEmpty()) return

        val legacyPassword = legacyPrefs.getString(KEY_PASSWORD, "").orEmpty()
        val legacyPort = legacyPrefs.getInt(KEY_PORT, DEFAULT_PORT)

        prefs.edit()
            .putString(KEY_USERNAME, legacyUsername)
            .putString(KEY_PASSWORD, legacyPassword)
            .putInt(KEY_PORT, legacyPort)
            .apply()

        legacyPrefs.edit().clear().apply()
    }

    fun loadConfig(): Config = Config(
        username = prefs.getString(KEY_USERNAME, "").orEmpty(),
        password = prefs.getString(KEY_PASSWORD, "").orEmpty(),
        port = prefs.getInt(KEY_PORT, DEFAULT_PORT),
        motionThreshold = prefs.getFloat(
            KEY_MOTION_THRESHOLD,
            DEFAULT_MOTION_THRESHOLD.toFloat()
        ).toDouble(),
        jpegQuality = prefs.getInt(KEY_JPEG_QUALITY, DEFAULT_JPEG_QUALITY),
        videoQuality = prefs.getString(KEY_VIDEO_QUALITY, DEFAULT_VIDEO_QUALITY)
            .orEmpty()
            .ifEmpty { DEFAULT_VIDEO_QUALITY }
    )

    fun saveConfig(config: Config) {
        prefs.edit()
            .putString(KEY_USERNAME, config.username)
            .putString(KEY_PASSWORD, config.password)
            .putInt(KEY_PORT, config.port)
            .putFloat(KEY_MOTION_THRESHOLD, config.motionThreshold.toFloat())
            .putInt(KEY_JPEG_QUALITY, config.jpegQuality)
            .putString(KEY_VIDEO_QUALITY, config.videoQuality)
            .apply()
    }

    fun setWasRunning(running: Boolean) {
        prefs.edit().putBoolean(KEY_WAS_RUNNING, running).apply()
    }

    fun wasRunning(): Boolean = prefs.getBoolean(KEY_WAS_RUNNING, false)

    fun hasValidCredentials(): Boolean {
        val config = loadConfig()
        return config.username.isNotEmpty() && config.password.isNotEmpty()
    }
}

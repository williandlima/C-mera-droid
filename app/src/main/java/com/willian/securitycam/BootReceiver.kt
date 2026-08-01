package com.willian.securitycam

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat

/**
 * Reinicia a câmera automaticamente depois que o celular reinicia, desde que o
 * usuário não a tenha parado manualmente antes e as credenciais já estejam
 * configuradas. Sem isso, um reboot (queda de energia, atualização do sistema)
 * deixaria o app parado até alguém reabri-lo manualmente.
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return

        val prefs = SecurityCamPrefs.getInstance(context)
        if (!prefs.wasRunning() || !prefs.hasValidCredentials()) return

        ContextCompat.startForegroundService(
            context,
            Intent(context, CameraStreamService::class.java)
        )
    }
}

package com.meshcentral.agent

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Connects when the device starts, and after updating the app. / Conecta al encender el aparato y tras actualizar la app. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        AgentSettings.load(context)
        val updated = intent?.action == Intent.ACTION_MY_PACKAGE_REPLACED
        if (updated || ((intent?.action == Intent.ACTION_BOOT_COMPLETED) && AgentSettings.startWithDevice)) MeshAgentService.start(context)
    }
}

package com.meshcentral.agent

import android.content.Context
import android.content.Intent

/** What the connection needs from Android. / Lo que la conexión necesita de Android. */
interface MeshAgentHost {
    val context: Context
    fun agentStateChanged()
    fun refreshInfo()
    fun showAlertMessage(title: String, msg: String)
    fun showToastMessage(msg: String)
    fun startProjection()
    fun stopProjection()
    fun runOnUiThread(action: () -> Unit)
    fun launchActivity(intent: Intent)
}

package com.meshcentral.agent

import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.os.Process
import android.util.Log

/**
 * Xiaomi's own permission to start by itself: without it, the system does not tell the app that the device was turned on.
 * El permiso propio de Xiaomi para arrancar solo: sin él, el sistema no avisa a la app de que el aparato se ha encendido.
 */
object XiaomiAutostart {
    val screen = Intent("miui.intent.action.OP_AUTO_START").addCategory(Intent.CATEGORY_DEFAULT)

    fun exists(context: Context) = context.packageManager.resolveActivity(screen, 0) != null

    /** Given, or impossible to know. / Concedido, o imposible de saber. */
    fun granted(context: Context): Boolean = try {
        val check = AppOpsManager::class.java.getMethod("checkOpNoThrow", Int::class.java, Int::class.java, String::class.java)
        check.invoke(context.getSystemService(AppOpsManager::class.java), AUTOSTART, Process.myUid(), context.packageName) == AppOpsManager.MODE_ALLOWED
    } catch (e: Exception) {
        Log.i("XiaomiAutostart", "Unable to know: $e")
        true
    }

    private const val AUTOSTART = 10008 // Xiaomi's number for it. / El número que le da Xiaomi.
}

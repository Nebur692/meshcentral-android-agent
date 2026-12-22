package com.meshcentral.agent

import android.content.Intent
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import org.json.JSONObject

/**
 * Asks Android for the screen, which only an activity may do. It shows nothing of its own and leaves at once, so what
 * was in use stays in view. / Pide la pantalla a Android, cosa que solo puede hacer una actividad. No enseña nada suyo y se
 * va enseguida, para que siga a la vista lo que se estaba usando.
 */
class ProjectionActivity : AppCompatActivity() {
    private val ask = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val desktops = meshAgent?.tunnels?.toList()?.filter { (it.usage == 2) && (it.state == 2) } ?: emptyList()
        val data = result.data
        if ((result.resultCode == RESULT_OK) && (data != null)) {
            ContextCompat.startForegroundService(this, ScreenCaptureService.getStartIntent(this, result.resultCode, data))
            desktops.forEach { it.sendCtrlResponse(JSONObject().put("type", "console").put("msg", JSONObject.NULL).put("msgid", 0)) }
        } else desktops.forEach {
            it.sendCtrlResponse(JSONObject().put("type", "console").put("msg", "denied").put("msgid", 2))
            it.Stop()
        }
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return // The answer is on its way. / La respuesta está en camino.
        if ((g_ScreenCaptureService != null) || (meshAgent?.state != 3)) { finish(); return }
        val manager = getSystemService(MediaProjectionManager::class.java)
        // The whole screen, never a single app. / La pantalla entera, nunca una sola app.
        val request: Intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
            manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay()) else manager.createScreenCaptureIntent()
        ask.launch(request)
    }
}

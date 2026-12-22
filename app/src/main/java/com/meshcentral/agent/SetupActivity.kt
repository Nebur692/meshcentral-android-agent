package com.meshcentral.agent

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * What a person grants once so the device can be managed: one line for each thing, what it is for and whether it is done.
 * Lo que una persona concede una vez para poder manejar el aparato: una línea por cosa, para qué sirve y si ya está.
 */
class SetupActivity : AppCompatActivity() {
    private class Step(val title: Int, val why: Int, val done: (Context) -> Boolean, val open: (SetupActivity) -> Unit)

    private val ask = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { answers ->
        // Android stops asking after two refusals: its settings are the only way left. / Tras dos negativas, solo quedan los ajustes.
        if (answers.isNotEmpty() && answers.none { it.value } && answers.keys.none { shouldShowRequestPermissionRationale(it) }) openAppDetails()
        refresh()
    }

    private var explaining = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_setup)
        setSupportActionBar(findViewById(R.id.toolbar))
        supportActionBar?.setTitle(R.string.prepare_device)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        findViewById<View>(R.id.root).avoidBars()
        findViewById<Button>(R.id.setupDone).setOnClickListener { finish() }
        findViewById<Button>(R.id.setupRestricted).setOnClickListener { openAppDetails() }
        if (savedInstanceState?.getBoolean(EXPLAINING) == true) explainControl()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(EXPLAINING, explaining)
    }

    /**
     * What accessibility sees and where it goes, accepted before Android's screen opens. Only the button accepts.
     * Qué ve la accesibilidad y a dónde va, aceptado antes de abrir la pantalla de Android. Solo acepta el botón.
     */
    private fun explainControl() {
        explaining = true
        MaterialAlertDialogBuilder(this).setTitle(R.string.control_notice_title).setMessage(R.string.control_notice)
            .setPositiveButton(R.string.accept) { _, _ -> explaining = false; open(Settings.ACTION_ACCESSIBILITY_SETTINGS, false) }
            .setNegativeButton(R.string.not_now) { _, _ -> explaining = false }
            .setCancelable(false)
            .show()
    }

    override fun onSupportNavigateUp(): Boolean { finish(); return true }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        val list = findViewById<LinearLayout>(R.id.setupSteps)
        list.removeAllViews()
        for (step in steps(this)) {
            val row = layoutInflater.inflate(R.layout.setup_step, list, false)
            val done = step.done(this)
            row.findViewById<TextView>(R.id.stepTitle).setText(step.title)
            row.findViewById<TextView>(R.id.stepWhy).setText(step.why)
            row.findViewById<View>(R.id.stepReady).visibility = if (done) View.VISIBLE else View.GONE
            row.findViewById<Button>(R.id.stepButton).apply {
                visibility = if (done) View.GONE else View.VISIBLE
                contentDescription = getString(R.string.allow_what, getString(step.title))
                setOnClickListener { step.open(this@SetupActivity) }
            }
            list.addView(row)
        }
        val missing = missing(this)
        findViewById<TextView>(R.id.setupState).text =
            if (missing == 0) getString(R.string.setup_ready) else resources.getQuantityString(R.plurals.setup_missing, missing, missing)
        // Android 13 keeps accessibility from apps that did not come from a store until the person says so in the app's page.
        // Android 13 impide la accesibilidad a apps que no vienen de una tienda hasta que se permite en la ficha de la app.
        val restricted = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !controlReady(this) && !fromStore()
        findViewById<View>(R.id.setupRestrictedBox).visibility = if (restricted) View.VISIBLE else View.GONE
    }

    private fun fromStore(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
        runCatching { packageManager.getInstallSourceInfo(packageName).installingPackageName == "com.android.vending" }.getOrDefault(false)

    private fun openAppDetails() = open(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, true)

    // Some makers lack one of these screens: the app's page is always there. / Algún fabricante no tiene la pantalla: queda la ficha.
    private fun open(action: String, ofThisApp: Boolean) {
        val intent = if (ofThisApp) Intent(action, Uri.parse("package:$packageName")) else Intent(action)
        try { startActivity(intent) } catch (_: Exception) {
            runCatching { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) }
        }
    }

    companion object {
        private const val EXPLAINING = "explaining"

        private fun granted(context: Context, permission: String) =
            ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

        private fun controlReady(context: Context): Boolean {
            val service = ComponentName(context, MeshInputAccessibilityService::class.java)
            return (Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: "")
                .split(':').any { ComponentName.unflattenFromString(it) == service }
        }

        private fun steps(context: Context): List<Step> = buildList {
            add(Step(R.string.step_control, R.string.step_control_why, { controlReady(it) }) { it.explainControl() })
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                add(Step(R.string.step_files, R.string.step_files_why, { Environment.isExternalStorageManager() }) { it.open(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, true) })
            } else {
                add(Step(R.string.step_files, R.string.step_files_why, { granted(it, Manifest.permission.WRITE_EXTERNAL_STORAGE) }) {
                    it.ask.launch(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE))
                })
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Step(R.string.step_notices, R.string.step_notices_why, { granted(it, Manifest.permission.POST_NOTIFICATIONS) }) { it.ask.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS)) })
            }
            add(Step(R.string.step_background, R.string.step_background_why, {
                (it.getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(it.packageName)
            }) { it.open(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, true) })
            if (XiaomiAutostart.exists(context)) add(Step(R.string.step_xiaomi, R.string.step_xiaomi_why, { XiaomiAutostart.granted(it) }) { screen -> runCatching { screen.startActivity(XiaomiAutostart.screen) } })
            // Lets the service open links and the screen dialog with the app closed. / Para abrir enlaces y el aviso con la app cerrada.
            add(Step(R.string.step_overlay, R.string.step_overlay_why, { Settings.canDrawOverlays(it) }) { it.open(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, true) })
        }

        /** How many things are left to grant. / Cuántas cosas faltan por conceder. */
        fun missing(context: Context): Int = steps(context).count { !it.done(context) }
    }
}

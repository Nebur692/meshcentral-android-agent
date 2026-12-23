package com.meshcentral.agent

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.View
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.budiyev.android.codescanner.CodeScanner
import com.budiyev.android.codescanner.CodeScannerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.zxing.BarcodeFormat

/** Reads the server's QR code and gives its link back. / Lee el código QR del servidor y devuelve su enlace. */
class ScannerActivity : AppCompatActivity() {
    private lateinit var scanner: CodeScanner
    private var allowed = false

    private val askCamera = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        allowed = granted
        if (granted) preview() else finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_scanner)
        findViewById<View>(R.id.root).avoidBars()
        setSupportActionBar(findViewById(R.id.toolbar))
        supportActionBar?.setTitle(R.string.setup_server)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        scanner = CodeScanner(this, findViewById<CodeScannerView>(R.id.scanner))
        scanner.formats = listOf(BarcodeFormat.QR_CODE)
        scanner.setErrorCallback { error -> runOnUiThread { cameraFailed(error) } }
        scanner.setDecodeCallback { result ->
            runOnUiThread {
                if (isMeshServerLinkValid(result.text)) {
                    setResult(RESULT_OK, Intent().putExtra(LINK, result.text))
                    finish()
                } else {
                    val key = "emparejar/darse-de-alta/dato-invalido"
                    Faults.report(key)
                    MaterialAlertDialogBuilder(this).setMessage(Faults.text(this, key, getString(R.string.invalid_qrcode)))
                        .setPositiveButton(android.R.string.ok, null).setOnDismissListener { if (!isFinishing && !isDestroyed) preview() }.show()
                }
            }
        }
        allowed = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        if (!allowed && (savedInstanceState == null)) askCamera.launch(Manifest.permission.CAMERA)
    }

    override fun onSupportNavigateUp(): Boolean { finish(); return true }

    override fun onResume() { super.onResume(); if (allowed) preview() }

    override fun onPause() { scanner.releaseResources(); super.onPause() }

    private fun preview() {
        try { scanner.startPreview() } catch (e: RuntimeException) { cameraFailed(e) }
    }

    private fun cameraFailed(error: Throwable) {
        if (isFinishing || isDestroyed) return
        val key = "emparejar/darse-de-alta/dispositivo-mudo"
        Faults.report(key, error)
        MaterialAlertDialogBuilder(this).setTitle(R.string.camera_unavailable).setMessage(Faults.text(this, key, getString(R.string.camera_unavailable_message)))
            .setPositiveButton(R.string.retry) { _, _ -> preview() }
            .setNegativeButton(android.R.string.cancel) { _, _ -> finish() }
            .setOnCancelListener { finish() }.show()
    }

    /** Gives the link read, or null. / Da el enlace leído, o null. */
    class Scan : ActivityResultContract<Unit, String?>() {
        override fun createIntent(context: Context, input: Unit) = Intent(context, ScannerActivity::class.java)
        override fun parseResult(resultCode: Int, intent: Intent?): String? = intent?.getStringExtra(LINK)?.takeIf { resultCode == RESULT_OK }
    }

    companion object { private const val LINK = "link" }
}

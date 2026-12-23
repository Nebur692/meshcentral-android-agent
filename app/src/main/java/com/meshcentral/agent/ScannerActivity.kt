package com.meshcentral.agent

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.util.Size
import android.view.View
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.TorchState
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.zxing.PlanarYUVLuminanceSource
import java.util.concurrent.Executors

/** Reads the server's QR code and gives its link back. / Lee el código QR del servidor y devuelve su enlace. */
class ScannerActivity : AppCompatActivity() {
    private val reading = Executors.newSingleThreadExecutor()
    // While a message is up no frame is read. / Con un mensaje delante no se lee ningún fotograma.
    @Volatile private var waiting = false

    private val askCamera = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) preview() else finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_scanner)
        findViewById<View>(R.id.root).avoidBars()
        setSupportActionBar(findViewById(R.id.toolbar))
        supportActionBar?.setTitle(R.string.setup_server)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) preview()
        else if (savedInstanceState == null) askCamera.launch(Manifest.permission.CAMERA)
    }

    override fun onDestroy() { reading.shutdown(); super.onDestroy() }

    override fun onSupportNavigateUp(): Boolean { finish(); return true }

    private fun preview() {
        val coming = ProcessCameraProvider.getInstance(this)
        coming.addListener({
            if (isFinishing || isDestroyed) return@addListener
            try { show(coming.get()) } catch (e: Exception) { cameraFailed(e) }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun show(cameras: ProcessCameraProvider) {
        val picture = Preview.Builder().build().also { it.surfaceProvider = findViewById<PreviewView>(R.id.scanner).surfaceProvider }
        val frames = ImageAnalysis.Builder()
            .setResolutionSelector(ResolutionSelector.Builder().setResolutionStrategy(
                ResolutionStrategy(Size(1280, 720), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)).build())
            .build()
        frames.setAnalyzer(reading) { frame -> frame.use { if (!waiting) read(it)?.let { text -> waiting = true; runOnUiThread { found(text) } } } }
        cameras.unbindAll()
        val any = if (cameras.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)) CameraSelector.DEFAULT_BACK_CAMERA else CameraSelector.DEFAULT_FRONT_CAMERA
        val camera = cameras.bindToLifecycle(this, any, picture, frames)
        camera.cameraInfo.cameraState.observe(this) { state -> state.error?.let { if (!waiting) { waiting = true; cameraFailed(it.cause ?: RuntimeException("camera error ${it.code}")) } } }
        findViewById<MaterialButton>(R.id.light).apply {
            visibility = if (camera.cameraInfo.hasFlashUnit()) View.VISIBLE else View.GONE
            setOnClickListener { camera.cameraControl.enableTorch(camera.cameraInfo.torchState.value != TorchState.ON) }
        }
    }

    /** The grey plane is all a code needs. / El plano de grises es todo lo que necesita un código. */
    private fun read(frame: ImageProxy): String? {
        val plane = frame.planes[0]
        val grey = ByteArray(plane.rowStride * frame.height)
        plane.buffer.apply { rewind(); get(grey, 0, minOf(remaining(), grey.size)) }
        return QrReader.read(PlanarYUVLuminanceSource(grey, plane.rowStride, frame.height, 0, 0, frame.width, frame.height, false))
    }

    private fun found(text: String) {
        if (isFinishing || isDestroyed) return
        if (isMeshServerLinkValid(text)) {
            setResult(RESULT_OK, Intent().putExtra(LINK, text))
            return finish()
        }
        val key = "emparejar/darse-de-alta/dato-invalido"
        Faults.report(key)
        MaterialAlertDialogBuilder(this).setMessage(Faults.text(this, key, getString(R.string.invalid_qrcode)))
            .setPositiveButton(android.R.string.ok, null).setOnDismissListener { waiting = false }.show()
    }

    private fun cameraFailed(error: Throwable) {
        if (isFinishing || isDestroyed) return
        val key = "emparejar/darse-de-alta/dispositivo-mudo"
        Faults.report(key, error)
        MaterialAlertDialogBuilder(this).setTitle(R.string.camera_unavailable).setMessage(Faults.text(this, key, getString(R.string.camera_unavailable_message)))
            .setPositiveButton(R.string.retry) { _, _ -> waiting = false; preview() }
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

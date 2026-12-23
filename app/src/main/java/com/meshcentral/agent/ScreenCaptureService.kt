package com.meshcentral.agent

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.app.Activity
import android.app.Notification
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.Display
import androidx.core.app.ServiceCompat
import androidx.core.util.Pair
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.json.JSONObject
import java.io.*
import java.nio.IntBuffer


class ScreenCaptureService : Service() {
    private var mMediaProjection: MediaProjection? = null
    private var mImageReader: ImageReader? = null
    private var mHandler: Handler? = null
    private var mHandlerThread: HandlerThread? = null
    private var mVirtualDisplay: VirtualDisplay? = null
    private var mProjectionCallback: MediaProjection.Callback? = null
    private var mDensity = 0
    private val displayManager by lazy { getSystemService(DISPLAY_SERVICE) as DisplayManager }
    var mWidth = 0
    var mHeight = 0
    private var projectionStopped = true
    @Volatile private var screenshots = false

    // Tile data
    private var tilesWide : Int = 0
    private var tilesHigh : Int = 0
    private var tilesFullWide : Int = 0
    private var tilesFullHigh : Int = 0
    private var tilesRemainingWidth : Int = 0
    private var tilesRemainingHeight : Int = 0
    private var tilesCount : Int = 0
    private var oldcrcs : IntArray? = null
    private var newcrcs : IntArray? = null

    // Sends what changed in a frame, wherever it came from. A projected one may be wider than the screen: its rows are padded.
    // Manda lo que cambió en una imagen, venga de donde venga. La de la proyección puede ser más ancha que la pantalla: sus filas llevan relleno.
    private fun processFrame(frame: Bitmap) {
        var bitmap = frame
        width = mWidth
        height = mHeight
        if (g_desktop_scalingLevel != 1024) {
            val newWidth = ((mWidth * g_desktop_scalingLevel) / 1024).coerceAtLeast(1)
            val newHeight = ((mHeight * g_desktop_scalingLevel) / 1024).coerceAtLeast(1)
            val matrix = Matrix().apply { setScale(newWidth.toFloat() / mWidth, newHeight.toFloat() / mHeight) }
            bitmap = Bitmap.createBitmap(frame, 0, 0, mWidth, mHeight, matrix, true)
            width = minOf(newWidth, bitmap.width)
            height = minOf(newHeight, bitmap.height)
        }

        // Setup or update the CRC buffer and tile information.
        val wt = (width / 64)
        val ht = (height / 64)
        if ((tilesFullWide != wt) || (tilesFullHigh != ht)) {
            tilesWide = wt
            tilesHigh = ht
            tilesFullWide = tilesWide
            tilesFullHigh = tilesHigh
            tilesRemainingWidth = (width % 64)
            tilesRemainingHeight = (height % 64)
            if (tilesRemainingWidth != 0) { tilesWide++ }
            if (tilesRemainingHeight != 0) { tilesHigh++ }
            tilesCount = (tilesWide * tilesHigh)
            oldcrcs = IntArray(tilesCount) // 64 x 64 tiles
            newcrcs = IntArray(tilesCount) // 64 x 64 tiles
        }

        // Compute all tile CRC's
        computeAllCRCs(bitmap)

        // Compute how many tiles have changed
        var changedTiles : Int = 0
        for (i in 0 until tilesCount) {
            if (oldcrcs!![i] != newcrcs!![i]) {
                changedTiles++
            }
        }
        still = if (changedTiles > 0) 0 else still + 1
        if (changedTiles > 0) {
            // If 85% of the all tiles have changed, send the entire screen
            if ((changedTiles * 100) >= (tilesCount * 85))
            {
                sendSubImage(bitmap, 0, 0, width, height)
                for (i in 0 until tilesCount) {
                    oldcrcs!![i] = newcrcs!![i]
                }
            }
            else
            {
                // Send all changed tiles
                // This version has horizontal & vertical optimization, JPEG as wide as possible then as high as possible
                var sendx : Int = -1
                var sendy : Int = 0
                var sendw : Int = 0
                for (i in 0 until tilesHigh)
                {
                    for (j in 0 until tilesWide)
                    {
                        val tileNumber : Int = (i * tilesWide) + j
                        if (oldcrcs!![tileNumber] != newcrcs!![tileNumber])
                        {
                            oldcrcs!![tileNumber] = newcrcs!![tileNumber]
                            if (sendx == -1) { sendx = j; sendy = i; sendw = 1; } else { sendw += 1; }
                        }
                        else
                        {
                            if (sendx != -1) { sendSubBitmapRow(bitmap, sendx, sendy, sendw); sendx = -1; }
                        }
                    }
                    if (sendx != -1) { sendSubBitmapRow(bitmap, sendx, sendy, sendw); sendx = -1; }
                }
                if (sendx != -1) { sendSubBitmapRow(bitmap, sendx, sendy, sendw); }
            }
        }
        if (bitmap !== frame) bitmap.recycle()
    }

    // The image a projection is read into, one for them all. / La imagen en que se lee una proyección, una para todas.
    private var projected: Bitmap? = null
    private var lastFrame = 0L
    private var frameWaiting = false
    private val waitingFrame = Runnable { frameWaiting = false; readFrame() }

    // As often as the viewer asks, and never past a full line: the one that waits is read later, so the last one always arrives.
    // Tan a menudo como pide quien mira, y nunca con la línea llena: la que espera se lee después, así la última siempre llega.
    private fun readFrame() {
        if (meshAgent == null) { stopProjection(); return }
        val reader = mImageReader ?: return
        val now = SystemClock.elapsedRealtime()
        val wait = if (checkDesktopTunnelPushback() >= 65535) 50L else lastFrame + g_desktop_frameRateLimiter.coerceIn(0, 5_000) - now
        if (wait > 0) {
            if (!frameWaiting) { frameWaiting = true; mHandler?.postDelayed(waitingFrame, wait) }
            return
        }
        lastFrame = now
        try {
            reader.acquireLatestImage()?.use { image ->
                if ((image.width != mWidth) || (image.height != mHeight)) return@use // From before a turn. / De antes de un giro.
                val plane = image.planes[0]
                val wide = plane.rowStride / plane.pixelStride
                val bitmap = projected?.takeIf { (it.width == wide) && (it.height == mHeight) }
                    ?: Bitmap.createBitmap(wide, mHeight, Bitmap.Config.ARGB_8888).also { projected = it }
                bitmap.copyPixelsFromBuffer(plane.buffer)
                processFrame(bitmap)
            }
        } catch (e: Exception) { frameFailed(e) }
    }

    // Once for each session: it would repeat with every frame. / Una vez por sesión: se repetiría con cada imagen.
    private var faultTold = false
    private fun frameFailed(error: Exception) {
        if (faultTold) return
        faultTold = true
        tellDesktops("pantalla/ver-pantalla/estado-imposible", "The screen could not be read.", error)
    }

    private fun tellDesktops(key: String, message: String, error: Exception?) {
        Faults.report(key, error)
        sendAgentConsole(Faults.console(key, message))
    }

    private fun sendSubBitmapRow(bm: Bitmap, x : Int, y : Int, w : Int) {
        var h : Int = (y + 1)
        var exit : Boolean = false
        while (h < tilesHigh) {
            // Check if the row is all different
            for (xx in x until (x + w)) {
                val tileNumber = (h * tilesWide) + xx
                if (oldcrcs!![tileNumber] == newcrcs!![tileNumber]) { exit = true; break; }
            }
            // If all different set the CRC's to the same, otherwise exit.
            if (!exit) {
                for (xx in x until (x + w)) {
                    val tileNumber : Int = (h * tilesWide) + xx
                    oldcrcs!![tileNumber] = newcrcs!![tileNumber]
                }
            } else {
                break
            }
            h++
        }
        h -= y
        sendSubImage(bm, x * 64, y * 64, w * 64, h * 64)
    }

    // The frame's pixels as they are, in one array for them all: asking the bitmap for them converts every colour.
    // Los píxeles de la imagen tal cual, en una matriz para todas: pedírselos al mapa de bits convierte cada color.
    private var pixels = IntArray(0)
    private var width = 0
    private var height = 0

    private fun computeAllCRCs(bm: Bitmap) {
        val stride = bm.rowBytes / 4
        if (pixels.size < stride * bm.height) pixels = IntArray(stride * bm.height)
        bm.copyPixelsToBuffer(IntBuffer.wrap(pixels))
        for (y in 0 until tilesHigh) {
            hashStrip(pixels, y * TILE * stride, stride, width, minOf(TILE, height - y * TILE), newcrcs!!, y * tilesWide)
        }
    }

    // Send a sub bitmap
    private fun sendSubImage(bm: Bitmap, x: Int, y: Int, w: Int, h :Int) {
        var ww = w
        var hh = h
        if (x + w > width) { ww = (width - x) }
        if (y + h > height) { hh = (height - y) }
        // Extract the sub bitmap if needed
        val whole = (ww == bm.width) && (hh == bm.height)
        val cropedBitmap: Bitmap = if (whole) bm else Bitmap.createBitmap(bm, x, y, ww, hh)
        // Write bitmap to a memory and build a jumbo command
        var bytesOut = ByteArrayOutputStream()
        var dos = DataOutputStream(bytesOut)
        dos.writeShort(27) // Jumbo command
        dos.writeShort(8) // Jumbo command size
        dos.writeInt(0) // Next command size (0 for now)
        dos.writeShort(3) // Image command
        dos.writeShort(0) // Image command size, 0 since jumbo is used
        dos.writeShort(x) // X
        dos.writeShort(y) // Y
        if (g_desktop_imageType == 4) { // WebP
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                cropedBitmap.compress(Bitmap.CompressFormat.WEBP_LOSSY, g_desktop_compressionLevel, dos)
            } else {
                @Suppress("DEPRECATION")
                cropedBitmap.compress(Bitmap.CompressFormat.WEBP, g_desktop_compressionLevel, dos)
            }
        } else if (g_desktop_imageType == 2) { // PNG
            cropedBitmap.compress(Bitmap.CompressFormat.PNG, g_desktop_compressionLevel, dos)
        } else { // JPEG (Default)
            cropedBitmap.compress(Bitmap.CompressFormat.JPEG, g_desktop_compressionLevel, dos)
        }
        if (!whole) cropedBitmap.recycle()
        var data = bytesOut.toByteArray()
        var cmdSize : Int = (data.size - 8)
        data[4] = (cmdSize shr 24).toByte()
        data[5] = (cmdSize shr 16).toByte()
        data[6] = (cmdSize shr 8).toByte()
        data[7] = (cmdSize).toByte()
        sendDesktopTunnelData(data.toByteString()) // Send the data to all remote desktop tunnels
    }

    // The screen turned, by hand or because an app asked. / La pantalla ha girado, a mano o porque lo pide una app.
    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = Unit
        override fun onDisplayRemoved(displayId: Int) = Unit
        override fun onDisplayChanged(displayId: Int) {
            if ((displayId != Display.DEFAULT_DISPLAY) || (mVirtualDisplay == null)) return
            val size = screenSize(this@ScreenCaptureService)
            if ((size.x == mWidth) && (size.y == mHeight)) return
            try {
                resetTileState()
                fitVirtualDisplay()
            } catch (e: Exception) {
                Log.w(TAG, "Unable to follow the screen", e)
            }
        }
    }

    private inner class MediaProjectionStopCallback : MediaProjection.Callback() {
        override fun onStop() {
            mHandler?.post {
                releaseDisplayResources()
                displayManager.unregisterDisplayListener(displayListener)
                mMediaProjection?.unregisterCallback(this@MediaProjectionStopCallback)
                mProjectionCallback = null
                // Tell the desktop tunnels and leave the foreground (fork). / Avisa a los túneles y sale del primer plano.
                cleanupAfterProjectionStop(true)
            }
        }
    }

    override fun onBind(intent: Intent): IBinder? {
        return null
    }

    override fun onCreate() {
        super.onCreate()
        mHandlerThread = HandlerThread("ScreenCaptureService")
        mHandlerThread!!.start()
        mHandler = Handler(mHandlerThread!!.looper)
    }

    override fun onDestroy() {
        wakeLock.release()
        if (screenshots) cancelNotification()
        screenshots = false
        mProjectionCallback?.let { mMediaProjection?.unregisterCallback(it) }
        mProjectionCallback = null
        displayManager.unregisterDisplayListener(displayListener)
        releaseDisplayResources()
        val mediaProjection = mMediaProjection
        mMediaProjection = null
        mediaProjection?.stop()
        if (g_ScreenCaptureService === this) g_ScreenCaptureService = null
        mHandler?.removeCallbacksAndMessages(null)
        mHandler = null
        mHandlerThread?.quitSafely()
        mHandlerThread = null
        super.onDestroy()
    }

    override fun onStartCommand(intent: Intent, flags: Int, startId: Int): Int {
        if (ScreenCaptureService.Companion.isStartCommand(intent)) {
            // Create notification
            val notification: Pair<Int, Notification> = NotificationUtils.getNotification(this)
            startForeground(notification.first!!, notification.second)
            // Start projection
            val resultCode = intent.getIntExtra(ScreenCaptureService.Companion.RESULT_CODE, Activity.RESULT_CANCELED)
            val data = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(ScreenCaptureService.Companion.DATA, Intent::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra<Intent>(ScreenCaptureService.Companion.DATA)
            }
            startProjection(resultCode, data)
        } else if (intent.getStringExtra(ACTION) == SCREENSHOTS) {
            startScreenshots()
        } else if (ScreenCaptureService.Companion.isStopCommand(intent)) {
            stopProjection()
            stopSelf()
        } else {
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun startProjection(resultCode: Int, data: Intent?) {
        val mpManager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        if (mMediaProjection == null) {
            var failure: Exception? = null
            try {
                mMediaProjection = mpManager.getMediaProjection(resultCode, data!!)
            } catch (e: Exception) {
                Log.w(TAG, "No projection", e)
                failure = e
            }
            if (mMediaProjection != null) {
                projectionStopped = false
                resetTileState() // force a keyframe when projection restarts
                // Display metrics
                mDensity = Resources.getSystem().displayMetrics.densityDpi
                // Create virtual display depending on device width / height
                fitVirtualDisplay()
                displayManager.registerDisplayListener(displayListener, mHandler)

                wakeLock.acquire(SESSION_LIMIT_MS)
                g_ScreenCaptureService = this
                updateTunnelDisplaySize()
                sendAgentConsole("Started display sharing")
            } else {
                tellDesktops("pantalla/ver-pantalla/no-autorizado", "Android does not give the screen. Open the desktop again.", failure)
                closeDesktopTunnels()
                cancelNotification()
                stopSelf()
            }
        }
    }

    /**
     * Screen by screenshots of the accessibility service: no system dialog, at most one every 333 ms (Android's limit).
     * La pantalla por capturas del servicio de accesibilidad: sin aviso del sistema, como mucho una cada 333 ms (tope de Android).
     */
    private fun startScreenshots() {
        if (screenshots || mMediaProjection != null) return
        screenshots = true
        projectionStopped = false
        resetTileState()
        wakeLock.acquire(SESSION_LIMIT_MS)
        g_ScreenCaptureService = this
        // The person holding the device always sees that the screen is being watched.
        // Quien tiene el aparato ve siempre que se está mirando su pantalla.
        NotificationUtils.getNotification(this)
        sendAgentConsole("Started display sharing")
        mHandler?.post { takeNextScreenshot() }
    }

    private fun takeNextScreenshot() {
        if (!screenshots || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        val service = MeshInputAccessibilityService.instance
        if (service == null) { cleanupAfterProjectionStop(true); return } // Turned off. / La han desactivado.
        if (checkDesktopTunnelPushback() >= 65535) { nextScreenshot(100); return }
        val started = SystemClock.elapsedRealtime()
        lastFrame = started
        service.takeScreenshot(Display.DEFAULT_DISPLAY, { r -> mHandler?.post(r) }, object : AccessibilityService.TakeScreenshotCallback {
            override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                try {
                    result.hardwareBuffer.use { buffer ->
                        val hardware = Bitmap.wrapHardwareBuffer(buffer, result.colorSpace) ?: return@use
                        val full = hardware.copy(Bitmap.Config.ARGB_8888, false)
                        hardware.recycle()
                        sendScreenshot(full)
                    }
                    refused = 0
                } catch (e: Exception) { frameFailed(e) }
                nextScreenshot((if (still < STILL_AFTER) SCREENSHOT_INTERVAL_MS else STILL_INTERVAL_MS) - (SystemClock.elapsedRealtime() - started))
            }

            override fun onFailure(errorCode: Int) {
                if ((errorCode != AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT) && (++refused == 5)) {
                    Faults.report("pantalla/ver-pantalla/dispositivo-mudo", null, errorCode)
                    sendAgentConsole(Faults.console("pantalla/ver-pantalla/dispositivo-mudo", "Android does not give screenshots ($errorCode). Turn the app's accessibility off and on."))
                }
                nextScreenshot(if (errorCode == AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT) 50 else 1000)
            }
        })
    }

    private var refused = 0

    // While nothing moves, one each second is enough, until someone touches from the server.
    // Mientras nada se mueve basta con una por segundo, hasta que alguien toque desde el servidor.
    private var still = 0
    private var shotWaiting = false
    private val nextShot = Runnable { shotWaiting = false; takeNextScreenshot() }

    private fun nextScreenshot(delay: Long) {
        shotWaiting = true
        mHandler?.postDelayed(nextShot, delay.coerceAtLeast(0))
    }

    /** Something is about to change. / Algo está a punto de cambiar. */
    fun hurry() {
        if (screenshots) mHandler?.post {
            still = 0
            if (shotWaiting) {
                mHandler?.removeCallbacks(nextShot)
                nextScreenshot(lastFrame + SCREENSHOT_INTERVAL_MS - SystemClock.elapsedRealtime())
            }
        }
    }

    private fun sendScreenshot(full: Bitmap) {
        val size = screenSize(this)
        if ((mWidth != size.x) || (mHeight != size.y)) {
            mWidth = size.x
            mHeight = size.y
            resetTileState()
            updateTunnelDisplaySize()
        }
        val frame = Bitmap.createScaledBitmap(full, mWidth, mHeight, true)
        processFrame(frame)
        if (frame !== full) frame.recycle()
        full.recycle()
    }

    private fun sendAgentConsole(r: String) {
        if (meshAgent != null) {
            meshAgent!!.sendConsoleResponse(r, sessionid = null)
        }
    }

    // Reset tile tracking so we treat the next capture as a fresh frame for the client.
    private fun resetTileState() {
        tilesWide = 0
        tilesHigh = 0
        tilesFullWide = 0
        tilesFullHigh = 0
        tilesRemainingWidth = 0
        tilesRemainingHeight = 0
        tilesCount = 0
        oldcrcs = null
        newcrcs = null
    }

    fun requestDesktopRefresh() {
        mHandler?.post {
            resetTileState()
            sendAgentConsole("Desktop refresh requested")
            // A still screen gives no new image: the last one goes again. / Una pantalla quieta no da otra imagen: va otra vez la última.
            projected?.let { try { processFrame(it) } catch (e: Exception) { frameFailed(e) } }
        }
        hurry()
    }

    private fun stopProjection() {
        if (mHandler != null) {
            mHandler!!.post {
                if (screenshots) cleanupAfterProjectionStop(false)
                if (mMediaProjection != null) {
                    mMediaProjection!!.stop()
                    cleanupAfterProjectionStop(false)
                }
            }
        }
    }

    // A session wakes the screen and keeps it on. / Una sesión enciende la pantalla y la mantiene encendida.
    @Suppress("DEPRECATION") // The only kind that wakes the screen from a service. / El único que la enciende desde un servicio.
    private val wakeLock by lazy {
        (getSystemService(POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "MeshAgent:desktop").apply { setReferenceCounted(false) }
    }

    private fun cancelNotification() =
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).cancel(NotificationUtils.NOTIFICATION_ID)

    private fun releaseDisplayResources() {
        mImageReader?.setOnImageAvailableListener(null, null)
        mImageReader?.close()
        mImageReader = null
        mVirtualDisplay?.release()
        mVirtualDisplay = null
        projected = null
    }

    private fun closeDesktopTunnels() {
        val agent = meshAgent ?: return
        val desktopTunnels = agent.tunnels.filter { it.usage == 2 }
        for (tunnel in desktopTunnels) {
            if (tunnel.state == 2) {
                val json = JSONObject()
                json.put("type", "console")
                json.put("msg", "Stopped display sharing")
                json.put("msgid", 0)
                tunnel.sendCtrlResponse(json)
            }
            tunnel.Stop()
        }
    }

    // Once per projection: tell the desktop tunnels, forget the projection and leave the foreground.
    // Una vez por proyección: avisa a los túneles de escritorio, olvida la proyección y sale del primer plano.
    private fun cleanupAfterProjectionStop(stopService: Boolean) {
        if (projectionStopped) return
        screenshots = false
        projectionStopped = true
        wakeLock.release()
        closeDesktopTunnels()
        if (g_ScreenCaptureService === this) g_ScreenCaptureService = null
        sendAgentConsole("Stopped display sharing")
        mMediaProjection = null
        cancelNotification()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        if (stopService) stopSelf()
    }

    @SuppressLint("WrongConstant")
    private fun fitVirtualDisplay() {
        val size = screenSize(this)
        mWidth = size.x
        mHeight = size.y

        sendAgentConsole("Screen: $mWidth x $mHeight")
        updateTunnelDisplaySize()

        // Start capture reader
        val before = mImageReader
        projected = null // Of another size. / De otro tamaño.
        val reader = ImageReader.newInstance(mWidth, mHeight, PixelFormat.RGBA_8888, 2)
        mImageReader = reader
        // Register media projection stop callback
        if (mProjectionCallback == null) {
            mProjectionCallback = this.MediaProjectionStopCallback()
            mMediaProjection!!.registerCallback(mProjectionCallback!!, mHandler)
        }
        reader.setOnImageAvailableListener({ readFrame() }, mHandler)
        // Android 14 allows one virtual display for each projection: it is resized, never made again.
        // Android 14 permite una pantalla virtual por proyección: se redimensiona, no se rehace.
        val display = mVirtualDisplay
        if (display == null) {
            mVirtualDisplay = mMediaProjection!!.createVirtualDisplay(ScreenCaptureService.Companion.SCREENCAP_NAME, mWidth, mHeight,
                mDensity, ScreenCaptureService.Companion.virtualDisplayFlags, reader.surface, null, mHandler)
        } else {
            display.resize(mWidth, mHeight, mDensity)
            display.surface = reader.surface
        }
        before?.setOnImageAvailableListener(null, null)
        before?.close()
    }

    companion object {
        private const val TAG = "ScreenCaptureService"
        private const val RESULT_CODE = "RESULT_CODE"
        private const val DATA = "DATA"
        private const val ACTION = "ACTION"
        private const val START = "START"
        private const val STOP = "STOP"
        private const val SCREENSHOTS = "SCREENSHOTS"
        private const val SCREENSHOT_INTERVAL_MS = 340L // Android refuses under 333. / Android rechaza menos de 333.
        private const val STILL_AFTER = 10 // Equal ones in a row. / Seguidas iguales.
        private const val STILL_INTERVAL_MS = 1000L
        private const val SESSION_LIMIT_MS = 12 * 60 * 60 * 1000L // In case a session never ends. / Por si una sesión no acaba nunca.
        private const val SCREENCAP_NAME = "screencap"
        fun getStartIntent(context: Context?, resultCode: Int, data: Intent?): Intent {
            val intent = Intent(context, ScreenCaptureService::class.java)
            intent.putExtra(ScreenCaptureService.Companion.ACTION, ScreenCaptureService.Companion.START)
            intent.putExtra(ScreenCaptureService.Companion.RESULT_CODE, resultCode)
            intent.putExtra(ScreenCaptureService.Companion.DATA, data)
            return intent
        }

        /** Can the screen be read without a system dialog? / ¿Se puede leer la pantalla sin aviso del sistema? */
        fun screenshotsAvailable(): Boolean =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && MeshInputAccessibilityService.instance != null

        fun getScreenshotsIntent(context: Context): Intent =
            Intent(context, ScreenCaptureService::class.java).putExtra(ACTION, SCREENSHOTS)

        fun getStopIntent(context: Context?): Intent {
            val intent = Intent(context, ScreenCaptureService::class.java)
            intent.putExtra(ScreenCaptureService.Companion.ACTION, ScreenCaptureService.Companion.STOP)
            return intent
        }

        private fun isStartCommand(intent: Intent): Boolean {
            return (intent.hasExtra(ScreenCaptureService.Companion.RESULT_CODE) && intent.hasExtra(ScreenCaptureService.Companion.DATA)
                    && intent.hasExtra(ScreenCaptureService.Companion.ACTION) && intent.getStringExtra(ScreenCaptureService.Companion.ACTION) == ScreenCaptureService.Companion.START)
        }

        private fun isStopCommand(intent: Intent): Boolean {
            return intent.hasExtra(ScreenCaptureService.Companion.ACTION) && intent.getStringExtra(ScreenCaptureService.Companion.ACTION) == ScreenCaptureService.Companion.STOP
        }

        private val virtualDisplayFlags: Int
        get() = DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY or DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC
    }

    fun updateTunnelDisplaySize() {
        if (meshAgent == null) return
        for (t in meshAgent!!.tunnels) {
            if ((t.state == 2) && (t.usage == 2)) { // If this is a connected desktop tunnel...
                t.updateDesktopDisplaySize() // Send updated screen size
            }
        }
    }

    fun checkNoMoreDesktopTunnels() {
        if (meshAgent == null) return
        var desktopTunnelCloud = 0
        for (t in meshAgent!!.tunnels) {
            // If this is a connected desktop tunnel, count it
            if ((t.state == 2) && (t.usage == 2)) { desktopTunnelCloud++ }
        }
        if (desktopTunnelCloud == 0) {
            resetTileState() // clear CRCs when all tunnels close so next viewer gets full image
            // If there are no more desktop tunnels, stop projection.
            // Always stop when remote user disconnects - projection will restart on-demand
            // when a new remote desktop session is requested.
            stopProjection()
            stopSelf()
        }
    }

    // Get the maximum outbound queue size of all remote desktop sockets
    fun checkDesktopTunnelPushback() : Long {
        if (meshAgent == null) return -1
        var maxQueueSize : Long = 0
        for (t in meshAgent!!.tunnels) {
            // If this is a connected desktop tunnel, count it
            if ((t.state == 2) && (t.usage == 2) && (t._webSocket != null)) {
                var qs : Long? = t._webSocket?.queueSize()
                if ((qs != null) && (qs > maxQueueSize)) { maxQueueSize = qs }
            }
        }
        return maxQueueSize
    }

    // Send data to all remote desktop sockets
    fun sendDesktopTunnelData(data: ByteString) {
        if (meshAgent == null) return
        for (t in meshAgent!!.tunnels) {
            // If this is a connected desktop tunnel, send the data
            if ((t.state == 2) && (t.usage == 2) && (t._webSocket != null)) {
                t._webSocket!!.send(data)
            }
        }
    }
}

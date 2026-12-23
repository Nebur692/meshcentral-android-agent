package com.meshcentral.agent

import android.accessibilityservice.AccessibilityService
import android.app.ActivityManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** What the server asks of the device outside a session. / Lo que el servidor pide al aparato fuera de una sesión. */
object DeviceActions {
    private const val TAG = "DeviceActions"
    private const val COMMAND_LIMIT = 512 * 1024
    private const val COMMAND_MINUTES = 10L

    private val main = Handler(Looper.getMainLooper())

    /** Reads the clipboard and gives its text, or null. / Lee el portapapeles y da su texto, o null. */
    fun readClipboard(context: Context, onText: (String?) -> Unit) {
        // From Android 10 only the app with the focus may read it: the accessibility service takes it for an instant.
        // Desde Android 10 solo lo lee la app con el foco: el servicio de accesibilidad lo toma un instante.
        val service = MeshInputAccessibilityService.instance
        if (service != null) service.withFocus { onText(clipboardText(context)) } else main.post { onText(clipboardText(context)) }
    }

    private fun clipboardText(context: Context): String? {
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        return runCatching { manager.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString() }.getOrNull()
    }

    // On the main thread: up to Android 7 the clipboard works nowhere else.
    // En el hilo principal: hasta Android 7 el portapapeles no funciona en otro.
    fun writeClipboard(context: Context, text: String, onDone: (Boolean) -> Unit) {
        main.post { onDone(runCatching {
        (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("", text))
        }.isSuccess) }
    }

    /** Memory and temperature. Android hides the processor load from apps. / Android oculta a las apps la carga del procesador. */
    fun usage(context: Context): JSONObject {
        val m = ActivityManager.MemoryInfo()
        (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(m)
        val used = 100.0 * (m.totalMem - m.availMem) / m.totalMem
        val thermals = JSONArray()
        context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1)
            ?.takeIf { it > 0 }?.let { thermals.put(JSONObject().put("CurrentTemperature", it / 10.0).put("InstanceName", "battery")) }
        return JSONObject()
            .put("cpu", JSONObject().put("cpus", JSONArray()))
            .put("memory", JSONObject().put("total", m.totalMem / 1024).put("free", m.availMem / 1024).put("percentFree", 100 - used).put("percentConsumed", used))
            .put("thermals", thermals)
    }

    /** Locks the screen (Android 9+, with the accessibility service). / Bloquea la pantalla. */
    fun lock(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
        MeshInputAccessibilityService.instance?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN) == true

    /** The Wake-on-LAN packet for a MAC address, or null. / El paquete de despertar para una MAC, o null. */
    fun magicPacket(mac: String): ByteArray? {
        val hex = mac.replace(":", "").replace("-", "")
        if (!hex.matches(Regex("[0-9a-fA-F]{12}"))) return null
        val address = ByteArray(6) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
        return ByteArray(102) { if (it < 6) 0xFF.toByte() else address[it % 6] }
    }

    fun wake(macs: List<String>) = thread(name = "wake") {
        val packets = macs.mapNotNull { magicPacket(it) }
        val targets = runCatching {
            NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }.flatMap { it.interfaceAddresses }.mapNotNull { it.broadcast }
        }.getOrDefault(emptyList()) + InetAddress.getByName("255.255.255.255")
        runCatching {
            DatagramSocket().use { socket ->
                socket.broadcast = true
                repeat(3) {
                    for (packet in packets) for (target in targets) runCatching { socket.send(DatagramPacket(packet, packet.size, target, 7)) }
                    Thread.sleep(50)
                }
            }
        }.onFailure { Log.w(TAG, "Wake failed", it) }
    }

    /** Runs commands in the device's shell and gives what they wrote. / Ejecuta órdenes en la shell y da lo que escribieron. */
    fun run(home: String, commands: String, onDone: (String) -> Unit) = thread(name = "commands") {
        val out = StringBuilder()
        try {
            val process = ProcessBuilder("/system/bin/sh").directory(java.io.File(home)).redirectErrorStream(true).start()
            val watchdog = thread(name = "commands-limit") {
                try { Thread.sleep(TimeUnit.MINUTES.toMillis(COMMAND_MINUTES)); process.destroy() } catch (_: InterruptedException) { }
            }
            thread(name = "commands-input") {
                runCatching { process.outputStream.use { it.write((commands.replace("\r", "") + "\nexit\n").toByteArray()) } }
            }
            process.inputStream.reader().use { reader ->
                val buffer = CharArray(4096)
                while (true) {
                    val n = reader.read(buffer)
                    if (n < 0) break
                    if (out.length < COMMAND_LIMIT) out.append(buffer, 0, n)
                }
            }
            process.waitFor()
            watchdog.interrupt()
        } catch (e: Exception) {
            Faults.report("ordenes/ejecutar-orden/estado-imposible", e)
            out.append(Faults.console("ordenes/ejecutar-orden/estado-imposible", "The device's shell did not start."))
        }
        onDone(out.toString())
    }
}

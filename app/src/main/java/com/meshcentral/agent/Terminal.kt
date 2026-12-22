package com.meshcentral.agent

import android.os.ParcelFileDescriptor
import android.util.Log
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.io.FileInputStream
import java.io.FileOutputStream
import kotlin.concurrent.thread

/**
 * MeshCentral's terminal (tunnel protocol 1): the device's own shell on a pseudo-terminal, with the app's rights.
 * El terminal de MeshCentral (protocolo 1): la shell del propio aparato en un pseudoterminal, con los permisos de la app.
 */
class Terminal(home: String, cols: Int, rows: Int, private val send: (ByteString) -> Unit, private val onEnd: () -> Unit) {
    private val pid: Int
    private val pty: ParcelFileDescriptor
    private val input: FileOutputStream
    private var closed = false

    init {
        val opened = open(home, rows, cols) ?: throw IllegalStateException("No terminal")
        pty = ParcelFileDescriptor.adoptFd(opened[0])
        pid = opened[1]
        input = FileOutputStream(pty.fileDescriptor)
        thread(name = "terminal") {
            val buffer = ByteArray(8192)
            try {
                val output = FileInputStream(pty.fileDescriptor)
                while (true) {
                    val n = output.read(buffer)
                    if (n <= 0) break
                    send(buffer.toByteString(0, n))
                }
            } catch (e: Exception) {
                Log.d("Terminal", "Shell ended: ${e.message}") // Reading a finished shell fails. / Leer una shell acabada falla.
            }
            onEnd()
        }
    }

    @Synchronized
    fun write(data: ByteArray) {
        if (!closed) runCatching { input.write(data) }
    }

    @Synchronized
    fun size(cols: Int, rows: Int) {
        if (!closed && cols in 1..1000 && rows in 1..1000) resize(pty.fd, rows, cols)
    }

    @Synchronized
    fun close() {
        if (closed) return
        closed = true
        kill(pid)
        runCatching { pty.close() }
    }

    companion object {
        init { System.loadLibrary("meshpty") }

        @JvmStatic private external fun open(home: String, rows: Int, cols: Int): IntArray?
        @JvmStatic private external fun resize(fd: Int, rows: Int, cols: Int)
        @JvmStatic private external fun kill(pid: Int)
    }
}

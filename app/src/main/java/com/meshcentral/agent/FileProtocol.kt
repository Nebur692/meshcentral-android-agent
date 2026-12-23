package com.meshcentral.agent

import android.util.Log
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * MeshCentral's files protocol (tunnel protocol 5) and basic file transfer (protocol 10), as the official agent core
 * speaks them (agents/meshcore.js), on the device's real storage. Paths are absolute POSIX paths; the root lists the
 * shared storage ("sdcard") and any other mounted volume. Needs "all files access" (MANAGE_EXTERNAL_STORAGE), granted
 * once on the device.
 *
 * El protocolo de ficheros de MeshCentral (protocolo 5 del túnel) y la transferencia básica (protocolo 10), como los
 * habla el núcleo del agente oficial, sobre el almacenamiento real del aparato. Las rutas son absolutas; la raíz enseña
 * el almacenamiento compartido («sdcard») y los demás volúmenes montados. Necesita «acceso a todos los ficheros», que
 * se concede una vez en el aparato.
 */
class FileProtocol(
    private val sendJson: (JSONObject) -> Unit,
    private val sendBinary: (ByteString) -> Unit,
    private val sendText: (String) -> Unit,
    private val logEvent: (id: Int, args: JSONArray, msg: String) -> Unit,
    private val queued: () -> Long,
    private val onFault: (key: String, message: String, error: Exception?) -> Unit = { _, _, _ -> },
    // Slow work (transfers, searches, zip) runs here, one at a time. / Lo lento va aquí, de uno en uno.
    private val worker: ExecutorService = Executors.newSingleThreadExecutor(),
) {
    private val logTag = "FileProtocol"
    private var uploadStream: FileOutputStream? = null
    private var uploadFile: File? = null
    private var uploadReqId: Any? = null
    private var uploadSize = 0L
    private var download: Download? = null
    @Volatile private var searchCancelled = false
    @Volatile private var zipCancelled = false
    @Volatile private var zipRunning = false

    private class Download(val id: Any?, val stream: InputStream)

    /** True when [bytes] were upload data. / Verdadero si [bytes] eran datos de una subida. */
    fun onBinary(bytes: ByteString): Boolean {
        val out = uploadStream ?: return false
        if (bytes.size > 0 && bytes[0].toInt() == '{'.code) return false
        try {
            // A leading zero escapes binary data that could look like JSON. / Un cero delante escapa datos binarios.
            if (bytes[0].toInt() == 0) { out.write(bytes.toByteArray(), 1, bytes.size - 1); uploadSize += bytes.size - 1 }
            else { out.write(bytes.toByteArray()); uploadSize += bytes.size }
        } catch (e: Exception) {
            onFault("archivos/subir/permisos-fichero", CANNOT_WRITE, e)
            closeUpload(delete = true)
            sendJson(JSONObject().put("action", "uploaderror").put("reqid", uploadReqId))
            return true
        }
        sendJson(JSONObject().put("action", "uploadack").put("reqid", uploadReqId))
        return true
    }

    fun onJson(cmd: JSONObject) {
        var path = cmd.optString("path", "")
        if (path.isNotEmpty() && !path.startsWith("/")) path = "/$path"
        when (cmd.optString("action")) {
            "ls" -> sendJson(directory(path).put("reqid", cmd.opt("reqid")))
            "mkdir" -> if (File(path).mkdirs()) logEvent(44, args(path), "Create folder: \"$path\"")
            "mkfile" -> if (runCatching { File(path).createNewFile() }.getOrDefault(false)) logEvent(164, args(path), "Create file: \"$path\"")
            "rm" -> remove(path, cmd.optJSONArray("delfiles"), cmd.optBoolean("rec"))
            "rename" -> {
                val from = File(path, cmd.optString("oldname"))
                val to = File(path, cmd.optString("newname"))
                if (isSafeFileName(cmd.optString("newname")) && from.renameTo(to)) logEvent(48, args(from.path, to.name), "Rename: \"${from.path}\" to \"${to.name}\"")
            }
            "copy", "move" -> copyOrMove(cmd, cmd.optString("action") == "move")
            "findfile" -> find(path, cmd.optString("filter"), cmd.opt("reqid"))
            "cancelfindfile" -> searchCancelled = true
            "download" -> download(cmd)
            "upload" -> startUpload(path, cmd)
            "uploaddone" -> uploadStream?.let {
                logEvent(105, args(uploadFile?.path ?: "", uploadSize), "Upload: \"${uploadFile?.path}\", Size: $uploadSize")
                val id = uploadReqId
                closeUpload(delete = false)
                sendJson(JSONObject().put("action", "uploaddone").put("reqid", id))
            }
            "uploadcancel" -> uploadStream?.let {
                val id = uploadReqId
                closeUpload(delete = true)
                sendJson(JSONObject().put("action", "uploadcancel").put("reqid", id))
            }
            "uploadhash" -> worker.execute {
                val f = if (cmd.has("name")) File(path, cmd.optString("name")) else File(path)
                sendJson(JSONObject().put("action", "uploadhash").put("reqid", cmd.opt("reqid")).put("path", cmd.opt("path"))
                    .put("name", cmd.opt("name")).put("tag", cmd.opt("tag")).put("hash", sha384(f) ?: JSONObject.NULL))
            }
            "zip" -> zip(path, cmd.optJSONArray("files"), cmd.optString("output"))
            "unzip" -> unzip(cmd.optString("input"), cmd.optString("dest"))
            "cancel" -> zipCancelled = true
            else -> Log.d(logTag, "Unknown files action ${cmd.optString("action")}")
        }
    }

    /** Protocol 10: send one file and let the server close. / Protocolo 10: manda un fichero y el servidor cierra. */
    fun transfer(name: String, onDone: () -> Unit) {
        val file = File(if (name.startsWith("/")) name else "/$name")
        if (!file.isFile || !file.canRead()) { sendText(JSONObject().put("op", "cancel").toString()); onDone(); return }
        logEvent(106, args(file.path, file.length()), "Download: \"${file.path}\", Size: ${file.length()}")
        sendText(JSONObject().put("op", "ok").put("size", file.length()).toString())
        worker.execute {
            try {
                FileInputStream(file).use { input ->
                    val buf = ByteArray(65536)
                    while (true) {
                        val len = input.read(buf)
                        if (len <= 0) break
                        sendBinary(buf.toByteString(0, len))
                        while (queued() > 1_000_000) Thread.sleep(50) // Let the socket drain. / Que se vacíe el socket.
                    }
                }
            } catch (e: Exception) {
                onFault("archivos/descargar/permisos-fichero", CANNOT_READ, e)
            }
            onDone()
        }
    }

    fun close() {
        closeUpload(delete = false)
        runCatching { download?.stream?.close() }
        download = null
        searchCancelled = true
        zipCancelled = true
        worker.shutdownNow()
    }

    private fun directory(path: String): JSONObject {
        val r = JSONObject().put("path", path)
        val dir = JSONArray()
        if (path == "" || path == "/") {
            // The root: the shared storage and the other volumes (SD cards, USB). / La raíz: compartido y demás volúmenes.
            dir.put(JSONObject().put("n", "sdcard").put("t", 2))
            File("/storage").listFiles()?.filter { it.name != "emulated" && it.name != "self" && it.canRead() }
                ?.forEach { dir.put(JSONObject().put("n", "storage/${it.name}").put("t", 2)) }
            return r.put("dir", dir)
        }
        val files = File(path).listFiles() ?: return r.put("dir", JSONObject.NULL)
        for (f in files) {
            if (f.isDirectory) dir.put(JSONObject().put("n", f.name).put("t", 2).put("d", iso(f.lastModified())))
            else dir.put(JSONObject().put("n", f.name).put("t", 3).put("s", f.length()).put("d", iso(f.lastModified())))
        }
        return r.put("dir", dir)
    }

    private fun remove(path: String, names: JSONArray?, recursive: Boolean) {
        names ?: return
        for (i in 0 until names.length()) {
            val target = File(path, names.optString(i))
            val count = if (recursive) countAndDelete(target) else if (target.delete()) 1 else 0
            if (target.exists()) onFault("archivos/limpiar/permisos-fichero", "Android does not let this file be deleted.", null)
            when {
                count == 1 && !recursive -> logEvent(45, args(target.path), "Delete: \"${target.path}\"")
                recursive -> logEvent(46, args(target.path, count), "Delete recursive: \"${target.path}\", $count element(s) removed")
                else -> logEvent(47, args(target.path, count), "Delete: \"${target.path}\", $count element(s) removed")
            }
        }
    }

    private fun countAndDelete(f: File): Int {
        var n = 0
        if (f.isDirectory) f.listFiles()?.forEach { n += countAndDelete(it) }
        if (f.delete()) n++
        return n
    }

    private fun copyOrMove(cmd: JSONObject, move: Boolean) {
        val names = cmd.optJSONArray("names") ?: return
        val from = cmd.optString("scpath").let { if (it.startsWith("/")) it else "/$it" }
        val to = cmd.optString("dspath").let { if (it.startsWith("/")) it else "/$it" }
        for (i in 0 until names.length()) {
            val sc = File(from, names.optString(i))
            val ds = File(to, names.optString(i))
            if (sc.path == ds.path) continue
            if (move) logEvent(52, args(sc.path, ds.path), "Move: \"${sc.path}\" to \"${ds.path}\"")
            else logEvent(51, args(sc.path, ds.path), "Copy: \"${sc.path}\" to \"${ds.path}\"")
            try {
                if (move && sc.renameTo(ds)) continue
                sc.copyRecursively(ds, overwrite = true)
                if (move) sc.deleteRecursively()
            } catch (e: Exception) {
                onFault("archivos/copiar-archivos/permisos-fichero", "The file could not be copied or moved.", e)
            }
        }
    }

    private fun find(path: String, filter: String, reqid: Any?) {
        searchCancelled = false
        val pattern = globToRegex(filter.ifEmpty { "*" })
        worker.execute {
            val base = File(path)
            fun walk(dir: File) {
                val list = dir.listFiles() ?: return
                for (f in list) {
                    if (searchCancelled) return
                    if (pattern.matches(f.name)) sendJson(JSONObject().put("action", "findfile").put("r", f.path.substring(base.path.length)).put("reqid", reqid))
                    if (f.isDirectory) walk(f)
                }
            }
            walk(base)
            sendJson(JSONObject().put("action", "findfile").put("r", JSONObject.NULL).put("reqid", reqid))
        }
    }

    private fun download(cmd: JSONObject) {
        val id = cmd.opt("id")
        var blocks = 0
        if (cmd.optString("sub") == "start") {
            runCatching { download?.stream?.close() }
            download = null
            val file = File(cmd.optString("path").let { if (it.startsWith("/")) it else "/$it" })
            logEvent(49, args(file.path), "Download: \"${file.path}\"")
            val stream = try { FileInputStream(file) } catch (e: java.io.IOException) { onFault("archivos/descargar/permisos-fichero", CANNOT_READ, e); null }
            if (stream == null) { sendJson(JSONObject().put("action", "download").put("sub", "cancel").put("id", id)); return }
            download = Download(id, stream)
            sendJson(JSONObject().put("action", "download").put("sub", "start").put("id", id))
        } else {
            val d = download ?: return
            if (d.id.toString() != id.toString()) return
            when (cmd.optString("sub")) {
                "startack" -> blocks = cmd.optInt("ack", 8)
                "ack" -> blocks = 1
                "stop" -> { runCatching { d.stream.close() }; download = null }
            }
        }
        // Blocks of 16380 bytes after a 4-byte header; 0x01000001 marks the last one.
        // Bloques de 16380 bytes tras una cabecera de 4; 0x01000001 marca el último.
        while (blocks-- > 0) {
            val d = download ?: return
            val buf = ByteArray(16384)
            var len = 0
            while (len < 16380) { val n = d.stream.read(buf, 4 + len, 16380 - len); if (n <= 0) break; len += n }
            val last = len < 16380
            buf[0] = 1; buf[1] = 0; buf[2] = 0; buf[3] = if (last) 1 else 0
            sendBinary(buf.toByteString(0, len + 4))
            if (last) { runCatching { d.stream.close() }; download = null; return }
        }
    }

    private fun startUpload(path: String, cmd: JSONObject) {
        closeUpload(delete = false)
        if (!cmd.has("path")) return
        val name = cmd.optString("name")
        if (name.isNotEmpty() && !isSafeFileName(name)) { sendJson(JSONObject().put("action", "uploaderror").put("reqid", cmd.opt("reqid"))); return }
        val file = if (name.isNotEmpty()) File(path, name) else File(path)
        try {
            uploadStream = FileOutputStream(file, cmd.optBoolean("append"))
        } catch (e: Exception) {
            onFault("archivos/subir/permisos-fichero", CANNOT_WRITE, e)
            sendJson(JSONObject().put("action", "uploaderror").put("reqid", cmd.opt("reqid")))
            return
        }
        uploadFile = file
        uploadReqId = cmd.opt("reqid")
        uploadSize = 0
        sendJson(JSONObject().put("action", "uploadstart").put("reqid", uploadReqId))
    }

    private fun closeUpload(delete: Boolean) {
        runCatching { uploadStream?.close() }
        if (delete) uploadFile?.delete()
        uploadStream = null
        uploadFile = null
        uploadReqId = null
        uploadSize = 0
    }

    private fun zip(path: String, files: JSONArray?, output: String) {
        if (zipRunning || files == null || !isSafeFileName(output)) return
        val sources = (0 until files.length()).map { File(path, files.optString(it)) }.filter { it.exists() }
        if (sources.isEmpty()) return
        zipRunning = true
        zipCancelled = false
        val out = File(path, output)
        sendJson(JSONObject().put("action", "dialogmessage").put("msg", "zipping"))
        worker.execute {
            try {
                ZipOutputStream(FileOutputStream(out)).use { zos ->
                    for (src in sources) src.walkTopDown().forEach { f ->
                        if (zipCancelled) return@forEach
                        val entry = f.relativeTo(File(path)).path + if (f.isDirectory) "/" else ""
                        sendJson(JSONObject().put("action", "dialogmessage").put("msg", "zippingFile").put("file", entry))
                        zos.putNextEntry(ZipEntry(entry))
                        if (f.isFile) FileInputStream(f).use { it.copyTo(zos) }
                        zos.closeEntry()
                    }
                }
                if (zipCancelled) out.delete()
            } catch (e: Exception) {
                onFault("archivos/comprimir/dato-corrupto", "The files could not be zipped.", e)
                out.delete()
            }
            zipRunning = false
            sendJson(JSONObject().put("action", "dialogmessage").put("msg", JSONObject.NULL))
            sendJson(JSONObject().put("action", "refresh"))
        }
    }

    private fun unzip(input: String, dest: String) {
        val zipFile = File(if (input.startsWith("/")) input else "/$input")
        val target = File(if (dest.startsWith("/")) dest else "/$dest").canonicalFile
        sendJson(JSONObject().put("action", "dialogmessage").put("msg", "unzipping"))
        worker.execute {
            try {
                ZipInputStream(FileInputStream(zipFile)).use { zis ->
                    while (true) {
                        val e = zis.nextEntry ?: break
                        val f = File(target, e.name).canonicalFile
                        // Never outside the destination ("zip slip"). / Nunca fuera del destino.
                        if (!f.path.startsWith(target.path + File.separator)) continue
                        if (e.isDirectory) f.mkdirs() else { f.parentFile?.mkdirs(); FileOutputStream(f).use { zis.copyTo(it) } }
                    }
                }
                sendJson(JSONObject().put("action", "dialogmessage").put("msg", JSONObject.NULL))
                sendJson(JSONObject().put("action", "refresh"))
            } catch (e: Exception) {
                onFault("archivos/comprimir/dato-corrupto", "The file could not be unzipped.", e)
                sendJson(JSONObject().put("action", "dialogmessage").put("msg", "unziperror").put("error", Faults.console("archivos/comprimir/dato-corrupto", "The file could not be unzipped.")))
            }
        }
    }

    private fun sha384(f: File): String? = runCatching {
        val md = MessageDigest.getInstance("SHA-384")
        FileInputStream(f).use { input -> val buf = ByteArray(65536); while (true) { val n = input.read(buf); if (n <= 0) break; md.update(buf, 0, n) } }
        md.digest().joinToString("") { "%02x".format(it) }
    }.getOrNull()

    private fun args(vararg a: Any): JSONArray = JSONArray().apply { a.forEach { put(it) } }

    private fun iso(ms: Long): String = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", java.util.Locale.ROOT)
        .apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }.format(java.util.Date(ms))

    companion object {
        private const val CANNOT_WRITE = "The file cannot be written there: no space, or files access is off on the device."
        private const val CANNOT_READ = "The file cannot be read: it is gone, or files access is off on the device."

        fun globToRegex(glob: String): Regex = Regex(
            glob.split('*').joinToString(".*") { part -> part.split('?').joinToString(".") { Regex.escape(it) } },
            RegexOption.IGNORE_CASE,
        )
    }
}

package com.meshcentral.agent

import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.Executors

/**
 * The files protocol against a real folder, with the messages the MeshCentral web sends.
 * El protocolo de ficheros contra una carpeta de verdad, con los mensajes que manda la web de MeshCentral.
 */
class FileProtocolTest {
    private lateinit var root: File
    private val json = mutableListOf<JSONObject>()
    private val binary = mutableListOf<ByteString>()
    private val text = mutableListOf<String>()
    private val events = mutableListOf<Int>()
    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var files: FileProtocol

    @Before
    fun setUp() {
        root = Files.createTempDirectory("files").toFile()
        files = FileProtocol(
            sendJson = { synchronized(json) { json.add(it) } },
            sendBinary = { synchronized(binary) { binary.add(it) } },
            sendText = { text.add(it) },
            logEvent = { id, _, _ -> events.add(id) },
            queued = { 0L },
            worker = worker,
        )
    }

    @After
    fun tearDown() {
        files.close()
        root.deleteRecursively()
    }

    private fun send(vararg pairs: Pair<String, Any?>) = files.onJson(JSONObject().apply { pairs.forEach { put(it.first, it.second) } })
    private fun drain() = worker.submit { }.get()
    private fun last(action: String) = synchronized(json) { json.last { it.optString("action") == action } }

    @Test
    fun listsFoldersAndFilesLikeTheOfficialAgent() {
        File(root, "dir").mkdir()
        File(root, "a.txt").writeText("hello")
        send("action" to "ls", "path" to root.path, "reqid" to 7)
        val r = json.last()
        assertEquals(7, r.getInt("reqid"))
        val dir = r.getJSONArray("dir")
        val byName = (0 until dir.length()).associate { dir.getJSONObject(it).getString("n") to dir.getJSONObject(it) }
        assertEquals(2, byName.getValue("dir").getInt("t"))
        assertEquals(3, byName.getValue("a.txt").getInt("t"))
        assertEquals(5L, byName.getValue("a.txt").getLong("s"))
        assertTrue(byName.getValue("a.txt").getString("d").endsWith("Z"))
    }

    @Test
    fun aMissingFolderListsAsNull() {
        send("action" to "ls", "path" to File(root, "nope").path, "reqid" to 1)
        assertTrue(json.last().isNull("dir"))
    }

    @Test
    fun theRootOffersTheSharedStorage() {
        send("action" to "ls", "path" to "", "reqid" to 1)
        assertEquals("sdcard", json.last().getJSONArray("dir").getJSONObject(0).getString("n"))
    }

    @Test
    fun createsRenamesCopiesMovesAndDeletes() {
        send("action" to "mkdir", "path" to File(root, "d1/d2").path)
        assertTrue(File(root, "d1/d2").isDirectory)
        send("action" to "mkfile", "path" to File(root, "d1/f.txt").path)
        assertTrue(File(root, "d1/f.txt").isFile)
        send("action" to "rename", "path" to File(root, "d1").path, "oldname" to "f.txt", "newname" to "g.txt")
        assertTrue(File(root, "d1/g.txt").isFile)
        send("action" to "rename", "path" to File(root, "d1").path, "oldname" to "g.txt", "newname" to "../escape.txt")
        assertTrue("a name with a path is refused", File(root, "d1/g.txt").isFile)
        send("action" to "copy", "scpath" to File(root, "d1").path, "dspath" to root.path, "names" to JSONArray(listOf("g.txt", "d2")))
        assertTrue(File(root, "g.txt").isFile && File(root, "d1/g.txt").isFile && File(root, "d2").isDirectory)
        send("action" to "move", "scpath" to root.path, "dspath" to File(root, "d1/d2").path, "names" to JSONArray(listOf("g.txt")))
        assertTrue(File(root, "d1/d2/g.txt").isFile)
        assertFalse(File(root, "g.txt").exists())
        send("action" to "rm", "path" to root.path, "delfiles" to JSONArray(listOf("d1")), "rec" to false)
        assertTrue("a full folder needs rec", File(root, "d1").exists())
        send("action" to "rm", "path" to root.path, "delfiles" to JSONArray(listOf("d1")), "rec" to true)
        assertFalse(File(root, "d1").exists())
        assertEquals(listOf(44, 164, 48, 51, 51, 52, 47, 46), events)
    }

    @Test
    fun uploadsWithEscapedAndPlainChunks() {
        send("action" to "upload", "reqid" to 3, "path" to root.path, "name" to "up.bin", "size" to 6)
        assertEquals("uploadstart", json.last().getString("action"))
        assertTrue(files.onBinary(byteArrayOf(0, '{'.code.toByte(), 2).toByteString()))
        assertTrue(files.onBinary(byteArrayOf(3, 4, 5).toByteString()))
        assertEquals("uploadack", json.last().getString("action"))
        assertFalse("JSON is not upload data", files.onBinary("{\"action\":\"uploaddone\"}".encodeToByteArray().toByteString()))
        send("action" to "uploaddone", "reqid" to 3)
        assertEquals("uploaddone", json.last().getString("action"))
        assertArrayEquals(byteArrayOf('{'.code.toByte(), 2, 3, 4, 5), File(root, "up.bin").readBytes())
        assertFalse("no upload open any more", files.onBinary(byteArrayOf(1).toByteString()))
    }

    @Test
    fun aCancelledUploadLeavesNoFile() {
        send("action" to "upload", "reqid" to 4, "path" to root.path, "name" to "half.bin")
        files.onBinary(byteArrayOf(1, 2).toByteString())
        send("action" to "uploadcancel", "reqid" to 4)
        assertEquals("uploadcancel", json.last().getString("action"))
        assertFalse(File(root, "half.bin").exists())
    }

    @Test
    fun downloadsInBlocksAndMarksTheLast() {
        val data = ByteArray(16380 + 100) { (it % 251).toByte() }
        File(root, "big.bin").writeBytes(data)
        send("action" to "download", "sub" to "start", "id" to 9, "path" to File(root, "big.bin").path)
        assertEquals("start", last("download").getString("sub"))
        send("action" to "download", "sub" to "startack", "id" to 9, "ack" to 8)
        assertEquals(2, binary.size)
        assertEquals(0, binary[0][3].toInt())
        assertEquals(1, binary[1][3].toInt())
        val got = binary[0].substring(4).toByteArray() + binary[1].substring(4).toByteArray()
        assertArrayEquals(data, got)
    }

    @Test
    fun aMissingDownloadIsCancelled() {
        send("action" to "download", "sub" to "start", "id" to 2, "path" to File(root, "nope").path)
        assertEquals("cancel", last("download").getString("sub"))
    }

    @Test
    fun transfersOneFileForProtocolTen() {
        File(root, "t.txt").writeText("abc")
        var done = false
        files.transfer(File(root, "t.txt").path) { done = true }
        drain()
        assertEquals(3L, JSONObject(text.single()).getLong("size"))
        assertEquals("abc", binary.single().utf8())
        assertTrue(done)
    }

    @Test
    fun zipsAndUnzipsAndNeverWritesOutsideTheDestination() {
        File(root, "src/sub").mkdirs()
        File(root, "src/sub/x.txt").writeText("x")
        send("action" to "zip", "path" to root.path, "files" to JSONArray(listOf("src")), "output" to "out.zip")
        drain()
        assertTrue(File(root, "out.zip").length() > 0)
        send("action" to "unzip", "input" to File(root, "out.zip").path, "dest" to File(root, "unz").path)
        drain()
        assertEquals("x", File(root, "unz/src/sub/x.txt").readText())
        assertEquals("refresh", json.last().getString("action"))
    }

    @Test
    fun findsByPatternAndEndsWithNull() {
        File(root, "a/b").mkdirs()
        File(root, "a/b/note.TXT").writeText("")
        File(root, "a/other.bin").writeText("")
        send("action" to "findfile", "path" to root.path, "filter" to "*.txt", "reqid" to 5)
        drain()
        val found = json.filter { it.optString("action") == "findfile" }
        assertEquals("/a/b/note.TXT", found[0].getString("r"))
        assertTrue(found.last().isNull("r"))
        assertEquals(2, found.size)
    }

    @Test
    fun hashesAFile() {
        File(root, "h.txt").writeText("abc")
        send("action" to "uploadhash", "reqid" to 1, "path" to root.path, "name" to "h.txt")
        drain()
        assertEquals(
            "cb00753f45a35e8bb5a03d699ac65007272c32ab0eded1631a8b605a43ff5bed8086072ba1e7cc2358baeca134c825a7",
            last("uploadhash").getString("hash"),
        )
    }
}

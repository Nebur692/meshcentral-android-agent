package com.meshcentral.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.IOException

/** Every code written in the sources is in the catalogue, and a report says nothing of anyone. / Todo código está catalogado y un informe no dice nada de nadie. */
class FaultsTest {
    private val sources = File("src/main/java/com/meshcentral/agent")
    private fun missing(keys: Collection<String>) = keys.filter { !Faults.code(it).startsWith("039-") }

    @Before fun read() = Faults.parse(File("../burburito.lock.json").readText())

    @Test fun everyCodeIsCatalogued() {
        val used = sources.listFiles()!!.flatMap { f -> Regex("\"([a-z]+/[a-z-]+/[a-z-]+)\"").findAll(f.readText()).map { it.groupValues[1] } }.toSet()
        assertTrue("the search no longer finds the codes: $used", used.size >= 25)
        assertEquals(emptyList<String>(), missing(used))
        val listed = Regex("\"([a-z]+/[a-z-]+/[a-z-]+)\": *\\{").findAll(File("../burburito.lock.json").readText()).map { it.groupValues[1] }.toSet()
        assertEquals("catalogued but never used", emptySet<String>(), listed - used)
    }

    @Test fun anUnknownCodeShows() = assertEquals(listOf("conexion/iniciar-sesion/inventado"), missing(listOf("conexion/iniciar-sesion/inventado", "conexion/iniciar-sesion/dns")))

    @Test fun aReportKeepsTheTraceAndNotTheMessage() {
        val error = IllegalStateException("mesh.example.com", IOException("/sdcard/secret.txt"))
        val trace = Faults.Silent(error).stackTraceToString()
        assertFalse(trace, trace.contains("example") || trace.contains("secret"))
        assertTrue(trace, trace.startsWith("java.lang.IllegalStateException") && trace.contains("Caused by: java.io.IOException") && trace.contains("FaultsTest"))
    }
}

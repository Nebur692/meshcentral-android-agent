package com.meshcentral.agent

/**
 * What a MeshCentral user may do on this device, with the official agent's rules (agents/meshcore.js).
 * Qué puede hacer un usuario de MeshCentral en este aparato, con las reglas del agente oficial.
 */
class MeshRights(private val value: Long) {
    private val admin = value == 0xFFFFFFFFL
    private fun has(bit: Long) = (value and bit) != 0L
    private fun denied(bit: Long) = !admin && has(bit)

    val desktop get() = (has(8) || has(256)) && !denied(65536)
    val input get() = admin || (has(8) && !has(256))
    val files get() = has(8) && !denied(1024)
    val terminal get() = has(8) && !denied(512)
    val messages get() = admin || has(16384)

    /** May a tunnel of this protocol open? / ¿Se puede abrir un túnel de este protocolo? */
    fun allows(usage: Int): Boolean = when (usage) {
        1 -> terminal
        2 -> desktop
        5, 10 -> files
        else -> false
    }
}

package com.meshcentral.agent

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtocolValidationTest {
    @Test
    fun acceptsValidMeshServerLink() {
        assertTrue(isMeshServerLinkValid("mc://mesh.example.com,certificateHash,deviceGroup"))
    }

    @Test
    fun rejectsMalformedMeshServerLinks() {
        assertFalse(isMeshServerLinkValid("https://mesh.example.com,certificateHash,deviceGroup"))
        assertFalse(isMeshServerLinkValid("mc://localhost,certificateHash,deviceGroup"))
        assertFalse(isMeshServerLinkValid("mc://mesh.example.com,ab,deviceGroup"))
        assertFalse(isMeshServerLinkValid("mc://mesh.example.com,certificateHash,ab"))
    }

    @Test
    fun acceptsAbsentOrMatchingTunnelUsage() {
        assertTrue(isTunnelUsageAllowed(null, 2))
        assertTrue(isTunnelUsageAllowed(5, 5))
    }

    @Test
    fun rejectsMismatchedTunnelUsage() {
        assertFalse(isTunnelUsageAllowed(2, 5))
    }

    @Test
    fun rejectsUnsafeFileNames() {
        assertTrue(isSafeFileName("photo.jpg"))
        assertFalse(isSafeFileName(".."))
        assertFalse(isSafeFileName("nested/photo.jpg"))
        assertFalse(isSafeFileName("..\\private.txt"))
    }

    @Test
    fun whatTheAgentSaysIsPlainAsciiAndKeepsItsText() {
        val text = "ñandú \uD83D\uDE00"
        val sent = asciiJson(org.json.JSONObject().put("a", text))
        assertTrue(sent.all { it.code < 128 })
        assertTrue(org.json.JSONObject(sent).getString("a") == text)
    }
}

package com.meshcentral.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceRulesTest {
    @Test
    fun anAdministratorMayDoEverything() {
        val r = MeshRights(4294967295L)
        assertTrue(listOf(1, 2, 5, 10).all { r.allows(it) } && r.input && r.messages)
    }

    @Test
    fun restrictionsCloseTheirTunnel() {
        assertFalse(MeshRights(8 + 512).allows(1))
        assertFalse(MeshRights(8 + 65536).allows(2))
        assertFalse(MeshRights(8 + 1024).allows(5))
        assertFalse(MeshRights(8 + 1024).allows(10))
        assertTrue(MeshRights(8).allows(1) && MeshRights(8).allows(2) && MeshRights(8).allows(5))
    }

    @Test
    fun viewOnlySeesButDoesNotTouch() {
        assertTrue(MeshRights(256).allows(2))
        assertFalse(MeshRights(256).input)
        assertFalse(MeshRights(8 + 256).input)
        assertFalse(MeshRights(256).allows(5))
    }

    @Test
    fun withoutRightsOrWithAnUnknownProtocolNothingOpens() {
        assertFalse(listOf(1, 2, 5, 10).any { MeshRights(0).allows(it) })
        assertFalse(MeshRights(4294967295L).allows(3))
    }

    @Test
    fun theWakePacketIsSixFfAndTheAddressSixteenTimes() {
        val p = DeviceActions.magicPacket("01:23:45:67:89:AB")!!
        assertEquals(102, p.size)
        assertTrue((0..5).all { p[it] == 0xFF.toByte() })
        assertTrue((1..16).all { p[it * 6] == 1.toByte() && p[it * 6 + 5] == 0xAB.toByte() })
        assertNull(DeviceActions.magicPacket("nonsense"))
    }
}

package com.meshcentral.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BackoffTest {
    @Test
    fun waitsLongerEachTimeUpToAMinuteAndStartsAgainAfterSuccess() {
        val b = Backoff()
        val waits = List(10) { b.next() }
        assertTrue("never at once", waits.first() >= 1_000)
        assertEquals(waits.sorted(), waits)
        assertEquals(60_000L, waits.last())
        b.reset()
        assertEquals(waits.first(), b.next())
    }
}

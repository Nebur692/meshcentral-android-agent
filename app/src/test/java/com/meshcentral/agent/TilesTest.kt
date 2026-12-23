package com.meshcentral.agent

import org.junit.Assert.assertEquals
import org.junit.Test

class TilesTest {
    private val width = 150 // Two whole squares and a narrow one. / Dos cuadros enteros y uno estrecho.
    private val stride = 160 // The rows of a projection are padded. / Las filas de una proyección llevan relleno.
    private val before = IntArray(7 + stride * 40) { it * 31 }

    private fun hashes(pixels: IntArray) = IntArray(4).also { hashStrip(pixels, 7, stride, width, 40, it, 1) }
    private fun changed(pixels: IntArray) = hashes(before).zip(hashes(pixels)).mapIndexedNotNull { i, (a, b) -> if (a != b) i else null }

    @Test fun samePixelsSameHashes() = assertEquals(emptyList<Int>(), changed(before.copyOf()))

    @Test fun onePixelChangesOnlyItsSquare() {
        for ((x, tile) in listOf(0 to 1, 63 to 1, 64 to 2, 127 to 2, 128 to 3, 149 to 3))
            assertEquals(listOf(tile), changed(before.copyOf().also { val i = 7 + 39 * stride + x; it[i] = it[i] xor 1 }))
    }

    @Test fun thePaddingDoesNotCount() = assertEquals(emptyList<Int>(), changed(before.copyOf().also { it[7 + width] = 5 }))

    @Test fun theOrderCounts() = assertEquals(listOf(1), changed(before.copyOf().also { val a = it[15]; it[15] = it[16]; it[16] = a }))
}

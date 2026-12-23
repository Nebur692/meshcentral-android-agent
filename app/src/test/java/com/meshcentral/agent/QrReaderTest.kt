package com.meshcentral.agent

import com.google.zxing.LuminanceSource
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.google.zxing.qrcode.encoder.Encoder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.random.Random

/** The pairing code as MeshCentral's website draws it, in light and in dark mode. / El código de alta como lo pinta la web. */
class QrReaderTest {
    private val link = "mc://mesh.example.org:8443,${"aB3@".repeat(16)},${"x9\$K".repeat(16)}"
    private val code = Encoder.encode(link, ErrorCorrectionLevel.M).matrix

    /** A photo of the code: [cell] pixels a module, [margin] light modules around, then the page's [behind]. / Una foto del código. */
    private fun photo(cell: Float, margin: Int, behind: Int, degrees: Double, light: Int = 238, ink: Int = 0): LuminanceSource {
        val n = code.width
        val side = (cell * (n + 8) * 1.25f).toInt()
        val noise = Random(7)
        val a = Math.toRadians(degrees)
        val out = ByteArray(side * side) { i ->
            val x = (i % side - side / 2f) / cell; val y = (i / side - side / 2f) / cell
            val u = floor(x * cos(a) + y * sin(a) + n / 2f).toInt(); val v = floor(-x * sin(a) + y * cos(a) + n / 2f).toInt()
            val grey = when {
                u in 0 until n && v in 0 until n -> if (code.get(u, v).toInt() == 1) ink else light
                u in -margin until n + margin && v in -margin until n + margin -> light
                else -> behind
            }
            (grey + noise.nextInt(-9, 10)).coerceIn(0, 255).toByte()
        }
        return PlanarYUVLuminanceSource(out, side, side, 0, 0, side, side, false)
    }

    @Test fun `the website's code in dark mode, without its white margin`() {
        for (behind in listOf(0, 43, 90)) for (cell in listOf(5f, 7.3f, 11f)) for (turn in listOf(0.0, 4.0, -11.0, 90.0))
            assertEquals("behind $behind, cell $cell, turned $turn", link, QrReader.read(photo(cell, 0, behind, turn)))
    }

    @Test fun `with its margin, and in negative`() {
        for (turn in listOf(0.0, 7.0, 180.0)) {
            assertEquals(link, QrReader.read(photo(6f, 4, 43, turn)))
            assertEquals(link, QrReader.read(photo(6f, 4, 255, turn)))
            assertEquals(link, QrReader.read(photo(6f, 4, 10, turn, light = 10, ink = 238)))
        }
    }

    @Test fun `a picture without a code gives nothing`() {
        val noise = Random(3)
        for (block in listOf(1, 6, 17)) {
            val tiles = ByteArray(200 * 200) { noise.nextInt(256).toByte() }
            val grey = ByteArray(640 * 480) { i -> tiles[(i / 640 / block) * 200 % 40000 + i % 640 / block % 200] }
            assertNull(QrReader.read(PlanarYUVLuminanceSource(grey, 640, 480, 0, 0, 640, 480, false)))
        }
    }
}

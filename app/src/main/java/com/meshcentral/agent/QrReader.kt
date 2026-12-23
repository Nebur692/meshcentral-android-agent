package com.meshcentral.agent

import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.ResultPoint
import com.google.zxing.common.BitMatrix
import com.google.zxing.common.GridSampler
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.common.PerspectiveTransform
import com.google.zxing.qrcode.QRCodeReader
import com.google.zxing.qrcode.decoder.Decoder
import com.google.zxing.qrcode.decoder.Version
import com.google.zxing.qrcode.detector.Detector
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Reads a QR code, also one without its white margin on a dark background: MeshCentral's website in dark mode draws it like
 * that, the outer ring of the three corners melts into the background and the usual reader (ZXing's) never finds them.
 * Lee un código QR, también uno sin su margen blanco sobre fondo oscuro: así lo pinta la web de MeshCentral en modo oscuro;
 * el anillo exterior de las tres esquinas se funde con el fondo y el lector de siempre (el de ZXing) no las encuentra.
 */
internal object QrReader {
    fun read(image: LuminanceSource): String? = readOne(image) ?: readOne(image.invert())

    private fun readOne(image: LuminanceSource): String? {
        val bitmap = BinaryBitmap(HybridBinarizer(image))
        try { return QRCodeReader().decode(bitmap, mapOf(DecodeHintType.CHARACTER_SET to "UTF-8")).text } catch (_: ReaderException) { }
        return try { WithoutMargin(bitmap.blackMatrix).read() } catch (_: ReaderException) { null }
    }

    private class Corner(x: Float, y: Float, val module: Float, var seen: Int = 1) : ResultPoint(x, y)

    /**
     * Finds the corners by what is always there, the dark 3×3 square inside its light ring (1:3:1), and leaves the outer
     * ring out. / Busca las esquinas por lo que está siempre, el cuadro oscuro de 3×3 dentro de su anillo claro (1:3:1).
     */
    private class WithoutMargin(private val dark: BitMatrix) : Detector(dark) {
        fun read(): String? {
            val corners = corners()
            var tries = 0
            for (three in triples(corners)) {
                val points = arrayOf<ResultPoint>(three[0], three[1], three[2])
                ResultPoint.orderBestPatterns(points)
                val (bottomLeft, topLeft, topRight) = points
                val module = three.map { it.module }.average().toFloat()
                val side = (ResultPoint.distance(topLeft, topRight) + ResultPoint.distance(topLeft, bottomLeft)) / 2
                // The size of a code is 21, 25, 29…: the nearest ones to the measure. / El tamaño es 21, 25, 29…: los más cercanos.
                val version = ((side / module + 7 - 17) / 4).roundToInt()
                for (v in listOf(version, version - 1, version + 1, version - 2, version + 2)) {
                    if (v !in 1..40) continue
                    if (++tries > MAX_TRIES) return null
                    try { return Decoder().decode(sample(Version.getVersionForNumber(v), side, topLeft, topRight, bottomLeft)).text } catch (_: ReaderException) { }
                }
            }
            return null
        }

        private fun sample(version: Version, side: Float, topLeft: ResultPoint, topRight: ResultPoint, bottomLeft: ResultPoint): BitMatrix {
            val n = version.dimensionForVersion
            val between = n - 7
            var x = topRight.x - topLeft.x + bottomLeft.x
            var y = topRight.y - topLeft.y + bottomLeft.y
            var at = n - 3.5f
            if (version.alignmentPatternCenters.isNotEmpty()) {
                // The small square near the fourth corner corrects a photo taken at an angle. / Corrige una foto hecha de lado.
                val back = 1 - 3f / between
                val ex = (topLeft.x + back * (x - topLeft.x)).toInt()
                val ey = (topLeft.y + back * (y - topLeft.y)).toInt()
                for (reach in intArrayOf(4, 8, 16)) {
                    val found = try { findAlignmentInRegion(side / between, ex, ey, reach.toFloat()) } catch (_: ReaderException) { null } ?: continue
                    x = found.x; y = found.y; at = n - 6.5f
                    break
                }
            }
            val end = n - 3.5f
            val grid = PerspectiveTransform.quadrilateralToQuadrilateral(3.5f, 3.5f, end, 3.5f, at, at, 3.5f, end,
                topLeft.x, topLeft.y, topRight.x, topRight.y, x, y, bottomLeft.x, bottomLeft.y)
            return GridSampler.getInstance().sampleGrid(dark, n, n, grid)
        }

        private fun corners(): List<Corner> {
            val found = ArrayList<Corner>()
            val w = dark.width
            for (y in 1 until dark.height step 2) {
                var x = 0
                while (x < w) {
                    while (x < w && !dark.get(x, y)) x++
                    val start = x
                    while (x < w && dark.get(x, y)) x++
                    if (x >= w || start == 0 || x - start < 4) continue
                    val c = check((start + x) / 2, y) ?: continue
                    val same = found.firstOrNull { abs(it.x - c.x) < c.module * 1.5f && abs(it.y - c.y) < c.module * 1.5f }
                    if (same != null) same.seen++ else found += c
                }
            }
            return found.filter { it.seen > 1 }.sortedByDescending { it.seen }.take(MAX_CORNERS)
        }

        /** Centred in both directions, with the light ring about one module wide. / Centrado en las dos direcciones. */
        private fun check(x: Int, y: Int): Corner? {
            val v = across(x, y, 0, 1) ?: return null
            val cy = y + v.first
            val h = across(x, cy.toInt(), 1, 0) ?: return null
            if (max(v.second, h.second) > 1.5f * minOf(v.second, h.second)) return null
            return Corner(x + h.first, cy, (v.second + h.second) / 6)
        }

        /** From the point both ways: how far the centre is and how long the dark run, or null. / El centro y el largo del tramo oscuro. */
        private fun across(x: Int, y: Int, dx: Int, dy: Int): Pair<Float, Float>? {
            fun run(from: Int, way: Int, wanted: Boolean): Int {
                var i = from
                while (true) {
                    val px = x + dx * way * i; val py = y + dy * way * i
                    if (px < 0 || py < 0 || px >= dark.width || py >= dark.height) return -1
                    if (dark.get(px, py) != wanted) return i
                    i++
                }
            }
            if (!dark.get(x, y)) return null
            val after = run(0, 1, true); val before = run(1, -1, true)
            if (after < 0 || before < 0) return null
            val length = (after + before - 1).toFloat()
            val afterRing = run(after, 1, false); val beforeRing = run(before, -1, false)
            if (afterRing < 0 || beforeRing < 0) return null
            val module = length / 3
            for (ring in intArrayOf(afterRing - after, beforeRing - before)) if (ring < module * 0.4f || ring > module * 1.8f) return null
            return (after - before + 1) / 2f to length
        }

        /** Threes of alike corners in a right angle with even sides, the squarest first. / Tríos en ángulo recto, el más cuadrado primero. */
        private fun triples(all: List<Corner>): List<List<Corner>> {
            val out = ArrayList<Pair<Float, List<Corner>>>()
            for (i in all.indices) for (j in i + 1 until all.size) for (k in j + 1 until all.size) {
                val t = listOf(all[i], all[j], all[k])
                if (t.maxOf { it.module } > 1.6f * t.minOf { it.module }) continue
                val d = listOf(ResultPoint.distance(t[0], t[1]), ResultPoint.distance(t[1], t[2]), ResultPoint.distance(t[0], t[2])).sorted()
                if (d[0] < 10 * t[0].module) continue
                val skew = abs(d[2] - hypot(d[0], d[1])) / d[2] + (d[1] - d[0]) / d[1]
                if (skew < 0.5f) out += skew to t
            }
            return out.sortedBy { it.first }.map { it.second }
        }
    }

    private const val MAX_CORNERS = 14
    // A frame without a code must not hold the camera back. / Un fotograma sin código no puede frenar la cámara.
    private const val MAX_TRIES = 40
}

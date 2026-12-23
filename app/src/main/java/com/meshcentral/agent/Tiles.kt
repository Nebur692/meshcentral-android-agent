package com.meshcentral.agent

/** The side of the squares the screen is compared in. / El lado de los cuadros en que se compara la pantalla. */
internal const val TILE = 64

@Suppress("NOTHING_TO_INLINE")
private inline fun mix(hash: Int, value: Int) = (hash.rotateLeft(5) xor value) * -0x61c88647

/**
 * A fingerprint for each square of a strip of up to [TILE] rows, which starts at [start] in an image of [stride] pixels a row,
 * into [out] from [first] on. It runs on every pixel of every frame: nothing allocated, and four sums side by side, which the
 * processor does at once.
 * Una huella por cada cuadro de una franja de hasta [TILE] filas, que empieza en [start] en una imagen de [stride] píxeles por
 * fila, en [out] desde [first]. Pasa por cada píxel de cada imagen: sin reservar nada, y con cuatro cuentas en paralelo, que el
 * procesador hace a la vez.
 */
internal fun hashStrip(pixels: IntArray, start: Int, stride: Int, width: Int, rows: Int, out: IntArray, first: Int) {
    var tile = first
    var left = 0
    while (left < width) {
        val right = minOf(left + TILE, width)
        var a = 1; var b = 2; var c = 3; var d = 4
        for (y in 0 until rows) {
            var i = start + y * stride + left
            val end = i + right - left
            while (i + 3 < end) {
                a = mix(a, pixels[i]); b = mix(b, pixels[i + 1]); c = mix(c, pixels[i + 2]); d = mix(d, pixels[i + 3])
                i += 4
            }
            while (i < end) a = mix(a, pixels[i++])
        }
        out[tile++] = mix(mix(mix(a, b), c), d)
        left = right
    }
}

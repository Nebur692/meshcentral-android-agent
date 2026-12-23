package es.com.mdm.errores

/*
 * JSON a mano, solo para escribir (la librería no trae dependencias). Admite lo que cabe en un contexto: mapas con claves
 * de texto, listas, texto, números finitos, booleanos y null. Cualquier otra cosa lanza IllegalArgumentException, que
 * quien llama recoge (un contexto con algo raro se quita; nunca llega a la app).
 */
internal object Json {
    fun escribe(valor: Any?): String = StringBuilder().also { escribe(valor, it) }.toString()

    private fun escribe(v: Any?, sb: StringBuilder) {
        when (v) {
            null -> sb.append("null")
            is String -> texto(v, sb)
            is Boolean -> sb.append(v)
            is Int, is Long, is Short, is Byte -> sb.append(v.toString())
            is Double -> { require(v.isFinite()) { "número no finito" }; sb.append(v.toString()) }
            is Float -> { require(v.isFinite()) { "número no finito" }; sb.append(v.toString()) }
            is Map<*, *> -> {
                sb.append('{')
                var primero = true
                for ((k, x) in v) {
                    require(k is String) { "clave que no es texto" }
                    if (!primero) sb.append(',')
                    primero = false
                    texto(k, sb)
                    sb.append(':')
                    escribe(x, sb)
                }
                sb.append('}')
            }
            is List<*> -> lista(v, sb)
            is Array<*> -> lista(v.asList(), sb)
            else -> throw IllegalArgumentException("tipo que no va en JSON: " + v.javaClass.simpleName)
        }
    }

    private fun lista(v: List<*>, sb: StringBuilder) {
        sb.append('[')
        v.forEachIndexed { i, x -> if (i > 0) sb.append(','); escribe(x, sb) }
        sb.append(']')
    }

    private const val HEX = "0123456789abcdef"

    /* Texto JSON. Un sustituto suelto (UTF-16 roto) sale como U+FFFD: en UTF-8 no existe. */
    fun texto(s: String, sb: StringBuilder) {
        sb.append('"')
        var i = 0
        while (i < s.length) {
            val c = s[i]
            when {
                c == '"' -> sb.append("\\\"")
                c == '\\' -> sb.append("\\\\")
                c == '\n' -> sb.append("\\n")
                c == '\r' -> sb.append("\\r")
                c == '\t' -> sb.append("\\t")
                c < ' ' -> sb.append("\\u00").append(HEX[c.code shr 4]).append(HEX[c.code and 15])
                Character.isHighSurrogate(c) && i + 1 < s.length && Character.isLowSurrogate(s[i + 1]) -> { sb.append(c).append(s[i + 1]); i++ }
                Character.isSurrogate(c) -> sb.append('�')
                else -> sb.append(c)
            }
            i++
        }
        sb.append('"')
    }
}

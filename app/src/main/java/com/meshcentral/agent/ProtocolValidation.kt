package com.meshcentral.agent


internal fun isMeshServerLinkValid(value: String): Boolean {
    if (!value.startsWith("mc://")) return false

    val parts = value.split(',')
    return parts.size >= 3 &&
        parts[0].length >= 8 &&
        parts[0].contains('.') &&
        parts[1].length >= 3 &&
        parts[2].length >= 3
}

internal fun isTunnelUsageAllowed(expectedUsage: Int?, actualUsage: Int): Boolean {
    return expectedUsage == null || expectedUsage == actualUsage
}

internal fun isSafeFileName(name: String): Boolean {
    return name.isNotEmpty() &&
        name != "." &&
        name != ".." &&
        !name.contains('/') &&
        !name.contains('\\') &&
        !name.contains('\u0000')
}

// The server reads an agent's bytes one by one, so accents and emoji arrive broken unless they are escaped.
// El servidor lee los bytes de un agente de uno en uno: tildes y emojis llegan rotos si no van escapados.
internal fun asciiJson(json: org.json.JSONObject): String =
    json.toString().let { text -> if (text.all { it.code < 128 }) text else buildString { for (c in text) if (c.code < 128) append(c) else append("\\u%04x".format(c.code)) } }

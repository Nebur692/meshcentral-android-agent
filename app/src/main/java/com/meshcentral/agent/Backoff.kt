package com.meshcentral.agent

/** How long to wait before trying again: soon at first, then once a minute. / Cuánto esperar antes de reintentar. */
class Backoff {
    private var failures = 0
    fun reset() { failures = 0 }
    fun next(): Long = STEPS[failures.coerceAtMost(STEPS.size - 1)].also { failures++ }

    private companion object { val STEPS = longArrayOf(1_000, 3_000, 10_000, 20_000, 40_000, 60_000) }
}

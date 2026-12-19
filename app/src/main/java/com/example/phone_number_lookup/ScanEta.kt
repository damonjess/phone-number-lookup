package com.example.phone_number_lookup

/**
 * Estimates the time left for a running scan from its progress and elapsed time.
 *
 * Returns null when there is not enough real progress yet, 0 when every counted step is
 * finished, and the remaining time in milliseconds otherwise.
 */
fun estimateScanRemainingMillis(
    startedAt: Long,
    done: Int,
    total: Int,
    now: Long,
    nominalTotalMs: Long? = null,
): Long? {
    if (startedAt <= 0L) return null
    val elapsed = (now - startedAt).coerceAtLeast(0L)
    if (total > 0 && done > 0) {
        if (done >= total) return 0L
        // Wait for a short sample so the first fast answer does not give a wild estimate.
        if (elapsed < 500L) return null
        val remaining = elapsed.toDouble() * (total - done).toDouble() / done.toDouble()
        return remaining.toLong().coerceAtLeast(0L)
    }
    if (nominalTotalMs != null && nominalTotalMs > 0L) {
        return (nominalTotalMs - elapsed).coerceAtLeast(0L)
    }
    return null
}

/** Short, plain text for the time left near the top of a scan. */
fun formatScanTimeLeft(remainingMs: Long?, finished: Boolean = false): String {
    if (finished || remainingMs == 0L) return "Time left: almost done"
    if (remainingMs == null) return "Time left: estimating…"
    val seconds = ((remainingMs + 999L) / 1000L).coerceAtLeast(1L)
    return when {
        seconds < 5L -> "Time left: under 5s"
        seconds < 60L -> "Time left: about ${seconds}s"
        else -> {
            val minutes = seconds / 60L
            val rest = seconds % 60L
            if (rest == 0L) "Time left: about ${minutes}m"
            else "Time left: about ${minutes}m ${rest}s"
        }
    }
}

package com.example.phone_number_lookup

/**
 * Tracks the progress of a running scan over time and estimates the time left.
 *
 * The estimate uses the recent pace, not only the average since the start, and it grows
 * while no step finishes. When new checks are added to the total (a new phase such as the
 * recovery or control pass), the pace starts again for the new phase, so the slow phase is
 * not judged by the speed of the fast first pass.
 */
class ScanEtaTracker {
    private data class Mark(val at: Long, val done: Int)

    private val marks = ArrayDeque<Mark>()
    private var trackedStart = Long.MIN_VALUE
    private var lastDone = Int.MIN_VALUE
    private var lastTotal = Int.MIN_VALUE
    private var phaseStartAt = 0L
    private var phaseStartDone = 0

    /** When the counted checks first reached the total, or 0 if they have not finished yet. */
    var countedFinishedAt: Long = 0L
        private set

    /** Remaining time in milliseconds, or null when there is not enough progress yet. */
    fun estimate(
        startedAt: Long,
        done: Int,
        total: Int,
        now: Long,
        nominalTotalMs: Long? = null,
    ): Long? {
        if (startedAt <= 0L) return null
        if (startedAt != trackedStart) {
            trackedStart = startedAt
            marks.clear()
            lastDone = Int.MIN_VALUE
            lastTotal = Int.MIN_VALUE
            phaseStartAt = 0L
            phaseStartDone = 0
            countedFinishedAt = 0L
        }
        val elapsed = (now - startedAt).coerceAtLeast(0L)
        if (done != lastDone || total != lastTotal) {
            val firstTotal = lastTotal == Int.MIN_VALUE
            val newPhase = total > 0 && !firstTotal && total != lastTotal
            lastDone = done
            lastTotal = total
            if (total > 0) {
                val at = maxOf(now, marks.lastOrNull()?.at ?: startedAt)
                when {
                    newPhase -> {
                        // A new phase adds checks; measure its pace from this point only.
                        marks.clear()
                        phaseStartAt = at
                        phaseStartDone = done
                        marks.addLast(Mark(at, done))
                    }
                    firstTotal -> {
                        phaseStartAt = startedAt
                        phaseStartDone = 0
                        marks.clear()
                        if (at > startedAt) marks.addLast(Mark(startedAt, 0))
                        marks.addLast(Mark(at, done))
                    }
                    else -> {
                        marks.addLast(Mark(at, done))
                        while (marks.size > 2 && marks[1].at < at - HISTORY_MS) marks.removeFirst()
                    }
                }
            }
        }
        if (total > 0) {
            if (done >= total) {
                if (countedFinishedAt == 0L) countedFinishedAt = now
            } else {
                countedFinishedAt = 0L
            }
        }
        if (total > 0 && done > 0) {
            if (done >= total) return 0L
            if (elapsed < 500L) return null
            val remaining = (total - done).toDouble()
            val lastMark = marks.lastOrNull() ?: Mark(maxOf(phaseStartAt, startedAt), done)
            val tail = (now - lastMark.at).coerceAtLeast(0L)

            // Pace over the recent window of this phase, anchored on the newest mark that
            // is at least one window old, or the first mark of the phase when it is younger.
            val windowStart = now - WINDOW_MS
            val anchor = marks.lastOrNull { it.at <= windowStart } ?: marks.firstOrNull() ?: lastMark
            val span = (lastMark.at - anchor.at).toDouble()
            val recentRate = if (span > 0.0) {
                (lastMark.done - anchor.done).toDouble() / span
            } else {
                Double.NaN
            }
            val phaseSpan = (now - phaseStartAt).toDouble()
            val phaseDone = done - phaseStartDone
            val phaseRate = if (phaseSpan > 0.0 && phaseDone > 0) {
                phaseDone.toDouble() / phaseSpan
            } else {
                Double.NaN
            }
            val rates = listOfNotNull(
                recentRate.takeIf { !it.isNaN() && it > 0.0 },
                phaseRate.takeIf { !it.isNaN() && it > 0.0 },
            )
            // No check in this phase has finished yet: wait instead of guessing from the old phase.
            if (rates.isEmpty()) return null
            val paceEta = remaining / rates.min()

            // An unanswered step has already taken at least [tail], so it needs at least
            // that long again. This makes the timer count up during a slow last step
            // instead of sitting on a tiny value.
            val stallEta = tail.toDouble() * STALL_FACTOR
            val eta = maxOf(paceEta, stallEta)
            return eta.toLong().coerceAtLeast(0L)
        }
        if (nominalTotalMs != null && nominalTotalMs > 0L) {
            return (nominalTotalMs - elapsed).coerceAtLeast(0L)
        }
        return null
    }

    private companion object {
        const val WINDOW_MS = 20_000L
        const val HISTORY_MS = 60_000L
        const val STALL_FACTOR = 1.5
    }
}

/**
 * Time left while the counted checks are done but a bounded finishing step still runs.
 * The budget starts when the counted checks finish, or when the cap from scan start ends
 * if that is later. It counts down to 0, so it never freezes on a fixed value.
 */
fun estimateFinishingRemainingMillis(
    startedAt: Long,
    countedFinishedAt: Long,
    finishingCapMs: Long?,
    finishingExtraMs: Long,
    now: Long,
): Long {
    if (startedAt <= 0L || countedFinishedAt <= 0L) return 0L
    val cap = finishingCapMs?.takeIf { it > 0L } ?: return 0L
    val deadline = maxOf(countedFinishedAt, startedAt + cap) + finishingExtraMs.coerceAtLeast(0L)
    return (deadline - now).coerceAtLeast(0L)
}

/** Short, plain text for the time left near the top of a scan. */
fun formatScanTimeLeft(remainingMs: Long?, finished: Boolean = false): String {
    if (finished || remainingMs == 0L) return "Time left: almost done"
    if (remainingMs == null) return "Time left: estimating…"
    return "Time left: about ${formatScanDuration(remainingMs)}"
}

/** Same, for a finishing step that has a known upper bound instead of a count. */
fun formatScanTimeLeftUpTo(remainingMs: Long?): String {
    if (remainingMs == null || remainingMs <= 0L) return "Time left: almost done"
    return "Time left: up to ${formatScanDuration(remainingMs)}"
}

private fun formatScanDuration(remainingMs: Long): String {
    val seconds = ((remainingMs + 999L) / 1000L).coerceAtLeast(1L)
    return if (seconds < 60L) {
        "${seconds}s"
    } else {
        val minutes = seconds / 60L
        val rest = seconds % 60L
        if (rest == 0L) "${minutes}m" else "${minutes}m ${rest}s"
    }
}

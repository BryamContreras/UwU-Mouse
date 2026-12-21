package dev.uwumouse.app.session

/**
 * An optional minimum spacing between drain starts during sustained mouse motion.
 * All times are receive-side uptime milliseconds. The input queue owns synchronization.
 */
class SteadyMotionDrainPacer {
    private var spacingMs = 0L
    private var lastDrainAt = -1L
    private var lastMotionAt = -1L
    private var reports = 0
    private var immediateUntilDrain = false
    private var previousX = 0f
    private var previousY = 0f
    private var lastNonzeroX = 0f
    private var lastNonzeroY = 0f

    fun configureSpacing(spacingMs: Long) {
        require(spacingMs >= 0L)
        this.spacingMs = spacingMs
        lastDrainAt = -1L
        interrupt()
    }

    fun motion(now: Long, dx: Float, dy: Float) {
        if (spacingMs == 0L || (dx == 0f && dy == 0f)) return
        val sameBurst = lastMotionAt >= 0L && now >= lastMotionAt && now - lastMotionAt <= BURST_GAP_MS
        val reversal = opposing(lastNonzeroX, dx) || opposing(lastNonzeroY, dy)
        val sameDirection = previousX.toDouble() * dx + previousY.toDouble() * dy > 0.0
        if (!sameBurst || reversal || !sameDirection) interrupt()

        lastMotionAt = now
        previousX = dx
        previousY = dy
        if (dx != 0f) lastNonzeroX = dx
        if (dy != 0f) lastNonzeroY = dy
        reports = minOf(reports + 1, IMMEDIATE_REPORTS + 1)
        if (reports <= IMMEDIATE_REPORTS) immediateUntilDrain = true
    }

    /** An enqueued control remains immediate even if more motion arrives before its drain. */
    fun interrupt() {
        lastMotionAt = -1L
        reports = 0
        immediateUntilDrain = true
        previousX = 0f
        previousY = 0f
        lastNonzeroX = 0f
        lastNonzeroY = 0f
    }

    fun drainStarted(now: Long) {
        if (spacingMs == 0L) return
        lastDrainAt = now
        immediateUntilDrain = false
    }

    fun notBefore(now: Long): Long {
        if (spacingMs == 0L || immediateUntilDrain || reports <= IMMEDIATE_REPORTS || lastDrainAt < 0L) return now
        return maxOf(now, lastDrainAt.coerceAtMost(Long.MAX_VALUE - spacingMs) + spacingMs)
    }

    private fun opposing(previous: Float, current: Float): Boolean =
        (previous > 0f && current < 0f) || (previous < 0f && current > 0f)

    private companion object {
        const val IMMEDIATE_REPORTS = 8
        const val BURST_GAP_MS = 12L
    }
}

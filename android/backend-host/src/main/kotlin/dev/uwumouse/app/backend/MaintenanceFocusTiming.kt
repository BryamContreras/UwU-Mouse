package dev.uwumouse.app.backend

/** Observations of task focus queries performed outside touch admission. */
internal class MaintenanceFocusTiming {
    private val intervals = LongArray(CAPACITY * ROW_SIZE)
    private var next = 0
    private var size = 0

    @Synchronized
    fun record(start: Long, end: Long, kind: Int) {
        val offset = next * ROW_SIZE
        intervals[offset] = start
        intervals[offset + 1] = end
        intervals[offset + 2] = kind.toLong()
        next = (next + 1) % CAPACITY
        size = minOf(size + 1, CAPACITY)
    }

    @Synchronized
    fun snapshot(): LongArray {
        val oldest = (next - size + CAPACITY) % CAPACITY
        return LongArray(size * ROW_SIZE).also { result ->
            for (index in 0 until size) {
                val offset = ((oldest + index) % CAPACITY) * ROW_SIZE
                intervals.copyInto(result, index * ROW_SIZE, offset, offset + ROW_SIZE)
            }
        }
    }

    companion object {
        const val APPLICATION_FOCUS = 1
        const val CAPTURE_CONTEXT = 2
        private const val CAPACITY = 256
        private const val ROW_SIZE = 3
    }
}

package dev.uwumouse.app.session

/** Producer arrays transfer to one queue entry and must not be mutated after construction. */
class RawMouseMotionBatch private constructor(
    @PublishedApi internal val timeStorage: LongArray,
    @PublishedApi internal val xStorage: FloatArray,
    @PublishedApi internal val yStorage: FloatArray,
    size: Int,
    movingSampleCount: Int,
    private val reusable: Boolean,
) {
    constructor(timesNanos: LongArray, xs: FloatArray, ys: FloatArray) : this(
        timesNanos, xs, ys, timesNanos.size, validateAndCount(timesNanos, xs, ys), false,
    )

    var size: Int = size
        private set
    var movingSampleCount: Int = movingSampleCount
        private set

    val timesNanos: LongArray get() = if(reusable) timeStorage.copyOf(size) else timeStorage
    val xs: FloatArray get() = if(reusable) xStorage.copyOf(size) else xStorage
    val ys: FloatArray get() = if(reusable) yStorage.copyOf(size) else yStorage
    val firstSampleTimeNanos: Long get() = timeStorage[0]
    val lastSampleTimeNanos: Long get() = timeStorage[size-1]

    internal fun setCoalescedSize(size: Int, moving: Int) {
        check(size in 1..timeStorage.size && moving in 0..size)
        this.size = size
        movingSampleCount = moving
    }

    inline fun filteredXSum(filter: (Float, Long) -> Float): Float {
        var sum=0.0
        for(index in 0 until size) if(xStorage[index]!=0f || yStorage[index]!=0f)
            sum+=filter(xStorage[index],timeStorage[index]).toDouble()
        return sum.toFloat()
    }
    fun ySum():Float {
        var sum=0.0
        for(index in 0 until size) sum+=yStorage[index].toDouble()
        return sum.toFloat()
    }
    /** Stateful compensation/filtering runs on original samples before MOVE delivery coalesces. */
    inline fun deliverMotion(deliver:(Float,Float,Long)->Boolean):Boolean {
        for(index in 0 until size) if(xStorage[index]!=0f || yStorage[index]!=0f) {
            if(!deliver(xStorage[index],yStorage[index],timeStorage[index])) return false
        }
        return true
    }
    fun moveCursor(cursor:CursorPositionPolicy,untilExclusive:Int=size,sensitivity:Float=1f) {
        require(untilExclusive in 0..size)
        // Native records are unique. Different devices may legitimately share a
        // timestamp or arrive in a different timestamp order.
        for(index in 0 until untilExclusive) cursor.moveInput(xStorage[index],yStorage[index],sensitivity)
    }

    internal companion object {
        const val MAX_SAMPLES = 256

        fun coalescedStorage(capacity: Int, reusable: Boolean = false) = RawMouseMotionBatch(
            LongArray(capacity), FloatArray(capacity), FloatArray(capacity), 0, 0, reusable,
        )

        private fun validateAndCount(times: LongArray, xs: FloatArray, ys: FloatArray): Int {
            val size = times.size
            require(size in 1..MAX_SAMPLES && xs.size == size && ys.size == size)
            var moving = 0
            for(index in 0 until size) {
                require(times[index]>=0L && xs[index].isFinite() && ys[index].isFinite())
                if(xs[index]!=0f || ys[index]!=0f) moving++
            }
            return moving
        }
    }
}

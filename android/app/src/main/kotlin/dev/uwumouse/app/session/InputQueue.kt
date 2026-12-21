package dev.uwumouse.app.session

import android.os.Handler
import android.os.SystemClock
/** Fixed storage. Profile merging is opt-in; the laboratory keeps its original merge rule. */
class InputQueue(private val worker: Handler, private val consume: (Int, Int, Float, Float, Long, Long) -> Unit,
    private val overflow: () -> Unit, private val beforeDrain: () -> Unit = {}, private val afterDrain: () -> Unit = {}) {
    private val buffer = InputQueueBuffer()
    private var scheduled = false
    private var delayed = false
    private var pacingMillis = 0L
    private var pacedDrains = 0L
    private var expeditedDrains = 0L
    private val pacing = SteadyMotionDrainPacer()
    private val entry = InputQueueEntry(reuseCoalescedMotion = true)
    /** Read only from the synchronous worker callback; avoids another boxed callback argument. */
    val consumingSampleTimeNanos:Long get()=entry.lastSampleTimeNanos
    /** Coalesced storage is valid only for the current synchronous consume callback. */
    val consumingMotionBatch:RawMouseMotionBatch? get()=entry.motionBatch
    private val drain = Runnable { runDrain(false) }
    private val delayedDrain = Runnable { runDrain(true) }

    private fun runDrain(fromTimer: Boolean) {
        synchronized(this) {
            // A control can promote the drain while the worker is already dequeuing the timer.
            if (!scheduled || delayed != fromTimer) return
            delayed = false
            if (pacingMillis != 0L) pacing.drainStarted(SystemClock.uptimeMillis())
        }
        beforeDrain()
        var observedEmpty = false
        try {
            val started = SystemClock.elapsedRealtimeNanos()
            for (ignored in 0 until 64) {
                val ready = synchronized(this) { buffer.pollInto(entry) }
                if (!ready) {
                    observedEmpty = true
                    break
                }
                consume(entry.type, entry.code, entry.x.toFloat(), entry.y.toFloat(), entry.enqueuedAtNanos, entry.generation)
                if (SystemClock.elapsedRealtimeNanos() - started >= 4_000_000L) break
            }
        } finally {
            // Flush while ownership is still scheduled. A producer arriving during
            // synchronous delivery is picked up by exactly one subsequent drain.
            try { afterDrain() } finally { scheduleMore(forceImmediate = !observedEmpty) }
        }
    }

    /** Caller holds this monitor. Promote a timer when a control or reversal must run now. */
    private fun requestDrainLocked(forceImmediate: Boolean = false): Boolean {
        if (scheduled && !delayed) return true
        if (buffer.size == 0) return true
        val now = if (pacingMillis == 0L) 0L else SystemClock.uptimeMillis()
        val due = if (pacingMillis == 0L || forceImmediate) now else pacing.notBefore(now)
        if (delayed) {
            if (due > now) return true
            worker.removeCallbacks(delayedDrain)
            expeditedDrains++
        }
        delayed = due > now
        scheduled = true
        if (delayed) pacedDrains++
        if (if (delayed) worker.postAtTime(delayedDrain, due) else worker.post(drain)) return true
        delayed = false
        scheduled = false
        buffer.clear()
        return false
    }

    private fun scheduleMore(forceImmediate: Boolean) {
        val failed = synchronized(this) {
            scheduled = false
            !requestDrainLocked(forceImmediate)
        }
        if (failed) overflow()
    }
    fun offer(type: Int, code: Int = 0, x: Float = 0f, y: Float = 0f, generation: Long = 0L,
              sampleTimeNanos: Long = InputQueueEntry.NO_SAMPLE_TIME): Boolean {
        val accepted=offerNative(type,code,x,y,generation,sampleTimeNanos)
        if(!accepted) overflow()
        return accepted
    }

    /** Queue-only ingress; callers holding native ownership report failure after releasing it. */
    fun offerNative(type:Int,code:Int=0,x:Float=0f,y:Float=0f,generation:Long=0L,
                    sampleTimeNanos:Long=InputQueueEntry.NO_SAMPLE_TIME):Boolean {
        val accepted = synchronized(this) {
            if (!buffer.offer(type, code, x, y, SystemClock.elapsedRealtimeNanos(), generation, sampleTimeNanos))
                return@synchronized false
            if (pacingMillis != 0L) {
                if (type == 3) pacing.motion(SystemClock.uptimeMillis(), x, y)
                else pacing.interrupt()
            }
            requestDrainLocked()
        }
        return accepted
    }
    fun offerMotionBatch(batch:RawMouseMotionBatch,generation:Long,pointerEpoch:Int=InputQueueEntry.NO_POINTER_EPOCH):Boolean {
        val accepted=offerNativeMotionBatch(batch,generation,pointerEpoch)
        if(!accepted) overflow()
        return accepted
    }

    /** No lifecycle callback is invoked while a native admission monitor may be held. */
    fun offerNativeMotionBatch(batch:RawMouseMotionBatch,generation:Long,
                               pointerEpoch:Int=InputQueueEntry.NO_POINTER_EPOCH):Boolean {
        val accepted=synchronized(this) {
            if(!buffer.offerMotionBatch(batch,SystemClock.elapsedRealtimeNanos(),generation,pointerEpoch)) return@synchronized false
            if(pacingMillis!=0L) {
                val now=SystemClock.uptimeMillis()
                batch.deliverMotion { dx,dy,_ -> pacing.motion(now,dx,dy);true }
            }
            requestDrainLocked()
        }
        return accepted
    }

    fun nativeOverflow() = overflow()

    fun offerNativeMouseReport(sampleTimeNanos:Long,dx:Float,dy:Float,buttons:Int,changed:Int,
                               generation:Long,pointerEpoch:Int):Boolean = synchronized(this) {
        if(!buffer.offerMouseReport(dx,dy,buttons,changed,SystemClock.elapsedRealtimeNanos(),generation,
                sampleTimeNanos,pointerEpoch)) return@synchronized false
        if(pacingMillis!=0L) {
            if(changed!=0) pacing.interrupt()
            else if(dx!=0f || dy!=0f) pacing.motion(SystemClock.uptimeMillis(),dx,dy)
        }
        requestDrainLocked()
    }
    @Synchronized fun configureSteadyMotionSpacing(millis: Long) {
        check(buffer.size == 0)
        pacing.configureSpacing(millis)
        pacingMillis = millis
        pacedDrains = 0L
        expeditedDrains = 0L
    }
    @Synchronized fun steadyMotionDiagnostics(): Map<String, Long> =
        mapOf("intervalMs" to pacingMillis, "timerPosts" to pacedDrains, "expedited" to expeditedDrains)
    /** Limits are raw relative deltas prepared from camera radius / absolute sensitivity. */
    @Synchronized fun configureCameraMerge(maxDx: Double, maxDy: Double, preserveSamples:Boolean=false) =
        buffer.configureCameraMerge(maxDx, maxDy, preserveSamples)
    @Synchronized fun disableCameraMerge() = buffer.disableCameraMerge()
    @Synchronized fun configureMotionBatchCoalescing(enabled:Boolean) = buffer.configureMotionBatchCoalescing(enabled)
    @Synchronized fun clear() {
        buffer.clear()
        pacing.interrupt()
    }
    @Synchronized fun isEmpty():Boolean = buffer.size==0
    @Synchronized fun resetMetrics() = buffer.resetMetrics()
    @Synchronized fun diagnostics(): InputQueueMetrics = buffer.diagnostics()
    @Synchronized fun metrics(): Pair<Int, Long> = buffer.maxDepth to buffer.mergedMoves
}

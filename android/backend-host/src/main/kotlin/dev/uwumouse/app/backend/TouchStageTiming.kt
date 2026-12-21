package dev.uwumouse.app.backend

import android.os.Bundle

/** One independent history per action. Keep all DOWNs and only slow MOVEs in their rings. */
internal class TouchStageTiming(private val recordDowns: Boolean = false) {
    private val first=LongArray(COLUMNS.size)
    private val worst=LongArray(COLUMNS.size)
    private val recent=LongArray(CAPACITY*COLUMNS.size)
    var sampleCount=0L
        private set
    private var retainedCount=0L

    fun reset() {
        sampleCount=0L
        retainedCount=0L
        first.fill(0L)
        worst.fill(0L)
    }

    // The caller serializes samples. Event and down time use uptime; durations use the same
    // elapsed realtime clock in both processes. No per-MOVE allocation or logging is needed.
    fun accepted(downTime:Long,eventTime:Long,focusStart:Long,focusEnd:Long,pipeStart:Long,
                 frameworkStart:Long,frameworkEnd:Long,pipeEnd:Long,finished:Long) {
        if(focusStart>focusEnd || focusEnd>pipeStart || pipeStart>frameworkStart ||
            frameworkStart>frameworkEnd || frameworkEnd>pipeEnd || pipeEnd>finished) return
        val total=finished-focusStart
        sampleCount++
        if(sampleCount==1L || total>worst.last()) {
            write(worst,0,downTime,eventTime,focusStart,focusEnd,pipeStart,frameworkStart,frameworkEnd,pipeEnd,finished)
        }
        if(sampleCount==1L) worst.copyInto(first)
        if(recordDowns || total>=SLOW_THRESHOLD_NANOS) {
            val offset=(retainedCount%CAPACITY).toInt()*COLUMNS.size
            write(recent,offset,downTime,eventTime,focusStart,focusEnd,pipeStart,frameworkStart,frameworkEnd,pipeEnd,finished)
            retainedCount++
        }
    }

    private fun write(row:LongArray,offset:Int,downTime:Long,eventTime:Long,focusStart:Long,
                      focusEnd:Long,pipeStart:Long,frameworkStart:Long,frameworkEnd:Long,pipeEnd:Long,finished:Long) {
        row[offset]=sampleCount
        row[offset+1]=downTime
        row[offset+2]=eventTime
        row[offset+3]=focusEnd-focusStart
        row[offset+4]=pipeStart-focusEnd
        row[offset+5]=frameworkStart-pipeStart
        row[offset+6]=frameworkEnd-frameworkStart
        row[offset+7]=pipeEnd-frameworkEnd
        row[offset+8]=finished-pipeEnd
        row[offset+9]=focusStart
        row[offset+10]=finished-focusStart
    }

    fun firstSample():LongArray = if(sampleCount==0L) longArrayOf() else first.copyOf()

    fun recentSamples():LongArray {
        val retained=minOf(retainedCount,CAPACITY.toLong()).toInt()
        val oldest=retainedCount-retained
        val chronological=LongArray(retained*COLUMNS.size)
        for(index in 0 until retained) {
            val offset=((oldest+index)%CAPACITY).toInt()*COLUMNS.size
            recent.copyInto(chronological,index*COLUMNS.size,offset,offset+COLUMNS.size)
        }
        return chronological
    }

    fun status():Bundle = Bundle().apply {
        putLong("sampleCount",sampleCount)
        if(!recordDowns) {
            putLong("slowCount",retainedCount)
            putDouble("slowThresholdMs",SLOW_THRESHOLD_NANOS/1e6)
        }
        putLongArray("first",firstSample())
        putStringArray("columns",COLUMNS.copyOf())
        putLongArray("worst",if(sampleCount==0L) longArrayOf() else worst.copyOf())
        putLongArray(if(recordDowns) "recent" else "recentSlow",recentSamples())
    }

    private companion object {
        const val CAPACITY=64
        const val SLOW_THRESHOLD_NANOS=12_000_000L
        val COLUMNS=arrayOf("sequence","downTimeUptimeMs","eventTimeUptimeMs","focusNanos",
            "journalPrepareNanos","submitToFrameworkNanos","frameworkNanos","frameworkToAckNanos",
            "journalAckNanos","focusStartedElapsedNanos","totalNanos")
    }
}

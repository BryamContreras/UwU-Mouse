package dev.uwumouse.app.backend

import dev.uwumouse.app.engine.TouchFrame

/** The synchronous decoder must not overwrite either recovery candidate. */
internal class WorkerTouchBuffers {
    internal class Buffer(count: Int) {
        val ids = IntArray(count)
        val xs = FloatArray(count)
        val ys = FloatArray(count)
    }

    private val buffersByCount = Array(10) { ArrayList<Buffer>(3) }

    fun next(count: Int, possible: TouchFrame?, admitted: TouchFrame?): Buffer {
        val buffers = buffersByCount[count - 1]
        for (index in buffers.indices) {
            val buffer = buffers[index]
            if (buffer.ids !== possible?.ids && buffer.ids !== admitted?.ids) return buffer
        }
        check(buffers.size < 3)
        return Buffer(count).also(buffers::add)
    }
}

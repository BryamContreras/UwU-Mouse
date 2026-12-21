package dev.uwumouse.app.backend

/** A complete worker reply distinguishes an Android return from an invocation failure. */
enum class WorkerTouchReply(val code: Int) {
    ANDROID_REJECTED(0),
    ACCEPTED(1),
    ANDROID_EXCEPTION(2),
    DIAGNOSTIC_REJECTED(3);

    /** A normal ACK may unblock the next frame while this worker writes its trace.
     * Failure and fault diagnostics must still be available before recovery starts. */
    internal inline fun complete(fault: Int, trace: () -> Unit, reply: () -> Unit) {
        if (this == ACCEPTED && fault == 0) {
            try { reply() } finally { trace() }
        } else {
            trace()
            reply()
        }
    }

    companion object {
        fun decode(code: Int): WorkerTouchReply = entries.getOrNull(code)?.takeIf { it.code == code }
            ?: throw IllegalStateException("Unknown touch acknowledgement: $code")
    }
}

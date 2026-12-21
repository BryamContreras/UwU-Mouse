package dev.uwumouse.windowcontext

import android.os.Bundle
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.system.Os
import android.system.OsConstants
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Privileged metadata cache. A shell process owns the WMS dump capability; the app only
 * receives detached metadata. snapshot() performs no Binder calls, parsing, disk or device IO.
 */
class ShellWindowContextProvider(
    private val refreshMs: Long = 250,
    private val maxAgeMs: Long = 750,
    private val onInvalid: (() -> Unit)? = null,
) : WindowContextProvider {
    private data class Cache(
        val capturedAt: Long,
        val parsed: ParsedWindowSnapshot,
        val selection: String = "unverified",
    )
    private val closed = AtomicBoolean(false)
    private val lastDemandNanos = AtomicLong(0L)
    @Volatile private var linkageFailed = false
    private val dumper = BoundedWindowDumper()
    val activeDumpTransport: String get() = dumper.transport
    val activeDumpSelection: String get() = cached.selection

    /**
     * Completed synchronous Binder dumps, oldest first, on the elapsedRealtimeNanos clock.
     * Each triple is start, end and command kind (1 visible, 2 displays, 3 windows).
     * The pipe fallback submits asynchronously and does not expose a comparable interval.
     */
    fun dumpTimingSnapshot(): LongArray = dumper.timingSnapshot()

    private val worker: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { task ->
        Thread(task, "UwUWindowContext").apply { isDaemon = true }
    }
    @Volatile private var cached = Cache(0, ParsedWindowSnapshot(false, reason = "not_ready"))

    init {
        check(Process.myUid() == 2000) { "Window metadata provider requires shell UID 2000" }
        require(refreshMs in 100..1000 && maxAgeMs in refreshMs..2000) { "Invalid window cache interval" }
        worker.scheduleWithFixedDelay(::refresh, 0, refreshMs, TimeUnit.MILLISECONDS)
    }

    private fun refresh() {
        if (closed.get() || linkageFailed) return
        val demanded = lastDemandNanos.get()
        val demandAge = System.nanoTime() - demanded
        if (demanded == 0L || demandAge !in 0..DEMAND_LEASE_NANOS) {
            // An idle guardian must not keep dumping WMS after every consumer has left.
            val previous = cached
            if (previous.parsed.reason != "idle_no_demand") {
                cached = Cache(SystemClock.uptimeMillis(), ParsedWindowSnapshot(false, reason = "idle_no_demand"))
                if (previous.parsed.valid) runCatching { onInvalid?.invoke() }
            }
            return
        }
        val started = SystemClock.uptimeMillis()
        val previous = cached.parsed.valid
        val next = try {
            val deadline = System.nanoTime() + DUMP_TIMEOUT_MS * 1_000_000
            // WMS uses its own visibility predicate here, including visible system windows.
            // Keep the same parser and independent display focus proof in both paths.
            val visible = readWindowSnapshot("visible", deadline)
            if (visible.valid) {
                Cache(started, visible, "visible")
            } else {
                val full = readWindowSnapshot("windows", deadline)
                Cache(started, full, if (full.valid) "windows" else "unverified")
            }
        } catch (_: LinkageError) {
            // Class initialization errors otherwise terminate a ScheduledFuture silently.
            // A broken class cannot be initialized again in this process: stop further IO.
            linkageFailed = true
            Cache(started, ParsedWindowSnapshot(false, reason = "window_runtime_linkage_error"))
        } catch (_: Exception) {
            // Exception messages can contain private window metadata. Retain only fixed codes.
            Cache(started, ParsedWindowSnapshot(false, reason = "dump_failed"))
        }
        if (closed.get()) return
        if (next.parsed.reason == "unknown_dump_header" || next.parsed.reason == "windows_missing_or_duplicate_footer") {
            dumper.usePipe()
        }
        cached = next
        if (previous && !next.parsed.valid) runCatching { onInvalid?.invoke() }
    }

    private fun readWindowSnapshot(selection: String, deadline: Long): ParsedWindowSnapshot {
        val windows = dumper.dump(arrayOf(selection), deadline, MAX_BYTES)
            ?: return ParsedWindowSnapshot(false, reason = "dump_windows_unavailable")
        if (!WindowDumpParser.hasWindowsHeader(windows.text)) {
            return ParsedWindowSnapshot(false, reason = "unknown_dump_header")
        }
        val displays = dumper.dump(arrayOf("displays"), deadline, MAX_BYTES - windows.bytes)
            ?: return ParsedWindowSnapshot(false, reason = "dump_displays_unavailable")
        return WindowDumpParser.parse(windows.text, displays.text)
    }

    private fun renewDemand() {
        // Renew demand only; waking the polling worker never performs work on this caller.
        if (!closed.get()) lastDemandNanos.set(System.nanoTime())
    }

    private fun isFresh(age: Long): Boolean = !closed.get() && age in 0..maxAgeMs

    /** Check the same cached metadata as snapshot() without serializing windows to Bundles. */
    fun admitsTargetWindow(packageName: String, displayId: Int, ownPackage: String,
                           ownUid: Int, resolveTargetUid: () -> Int?): Boolean {
        renewDemand()
        val copy = cached
        val age = SystemClock.uptimeMillis() - copy.capturedAt
        return isFresh(age) && copy.parsed.admitsTargetWindow(packageName, displayId, ownPackage, ownUid,
            resolveTargetUid)
    }

    override fun snapshot(): Bundle {
        renewDemand()
        val copy = cached
        val age = SystemClock.uptimeMillis() - copy.capturedAt
        val valid = isFresh(age) && copy.parsed.valid
        return Bundle().apply {
            putBoolean("valid", valid)
            putLong("capturedUptimeMs", copy.capturedAt)
            putLong("ageMs", age)
            putLong("maximumAgeMs", maxAgeMs)
            putLong("demandLeaseMs", DEMAND_LEASE_NANOS / 1_000_000)
            putString("source", "shell_wms_metadata")
            putString("error", when {
                closed.get() -> "closed"
                !copy.parsed.valid -> copy.parsed.reason
                !valid -> "stale_snapshot"
                else -> ""
            })
            putString("focusedPackage", if (valid) copy.parsed.focusedPackage else null)
            putInt("focusedDisplayId", if (valid) copy.parsed.focusedDisplayId else -1)
            val windows = if (valid) copy.parsed.windows.mapTo(ArrayList()) { entry ->
                Bundle().apply {
                    putInt("id", entry.id); putInt("type", entry.type); putInt("layoutType", entry.layoutType)
                    putString("packageName", entry.packageName); putInt("ownerUid", entry.ownerUid)
                    putInt("displayId", entry.displayId); putInt("layer", entry.layer)
                    putInt("left", entry.left); putInt("top", entry.top)
                    putInt("right", entry.right); putInt("bottom", entry.bottom)
                    // WMS frame bounds do not establish view-content bounds. Do not invent them.
                    putInt("contentLeft", entry.left); putInt("contentTop", entry.top)
                    putInt("contentRight", entry.right); putInt("contentBottom", entry.bottom)
                    putBoolean("contentBoundsVerified", false)
                    putBoolean("focused", entry.focused); putBoolean("visible", true)
                }
            } else arrayListOf()
            putParcelableArrayList("windows", windows)
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        cached = Cache(SystemClock.uptimeMillis(), ParsedWindowSnapshot(false, reason = "closed"))
        worker.shutdownNow()
        dumper.close()
    }

    companion object {
        private const val MAX_BYTES = 4 * 1024 * 1024
        private const val DUMP_TIMEOUT_MS = 500L
        private const val DEMAND_LEASE_NANOS = 3_000_000_000L
    }
}

/** Two reusable daemon threads, at most one bounded dump operation; no unbounded timeout retries. */
private class BoundedWindowDumper : AutoCloseable {
    data class Text(val text: String, val bytes: Int)
    private class Operation(val pipe: Array<ParcelFileDescriptor> = emptyArray()) {
        val accepted = AtomicBoolean(false)
        val result = ArrayBlockingQueue<Text>(1)
        fun close() { pipe.forEach { runCatching { it.close() } } }
    }

    private val pool = Executors.newFixedThreadPool(2) { task ->
        Thread(task, "UwUWindowDumpIO").apply { isDaemon = true }
    }
    private val active = AtomicReference<Operation?>()
    private val memoryReader = WindowDumpBuffer()
    private val closed = AtomicBoolean(false)
    @Volatile private var manager: IBinder? = null
    @Volatile private var useMemoryFile = true
    private val timings = LongArray(TIMING_CAPACITY * TIMING_FIELDS)
    private var nextTiming = 0
    private var timingCount = 0
    val transport: String get() = if (useMemoryFile) "memfd" else "pipe"

    fun usePipe() { useMemoryFile = false }

    @Synchronized
    private fun recordTiming(start: Long, end: Long, kind: Long) {
        val offset = nextTiming * TIMING_FIELDS
        timings[offset] = start
        timings[offset + 1] = end
        timings[offset + 2] = kind
        nextTiming = (nextTiming + 1) % TIMING_CAPACITY
        timingCount = minOf(timingCount + 1, TIMING_CAPACITY)
    }

    @Synchronized
    fun timingSnapshot(): LongArray {
        val oldest = (nextTiming + TIMING_CAPACITY - timingCount) % TIMING_CAPACITY
        val result = LongArray(timingCount * TIMING_FIELDS)
        val firstCount = minOf(timingCount, TIMING_CAPACITY - oldest)
        timings.copyInto(result, endIndex = (oldest + firstCount) * TIMING_FIELDS,
            startIndex = oldest * TIMING_FIELDS)
        timings.copyInto(result, destinationOffset = firstCount * TIMING_FIELDS,
            endIndex = (timingCount - firstCount) * TIMING_FIELDS)
        return result
    }

    fun dump(arguments: Array<String>, deadlineNanos: Long, maxBytes: Int): Text? {
        if (closed.get() || maxBytes <= 0 || System.nanoTime() >= deadlineNanos || active.get() != null) return null
        val binder = manager ?: (Class.forName("android.os.ServiceManager")
            .getMethod("checkService", String::class.java).invoke(null, "window") as? IBinder)
            ?.also { manager = it } ?: return null
        if (useMemoryFile) {
            val result = dumpMemoryFile(binder, arguments, deadlineNanos, maxBytes)
            if (result != null) return result
            usePipe()
            if (closed.get() || System.nanoTime() >= deadlineNanos || active.get() != null) return null
        }
        val operation = Operation(ParcelFileDescriptor.createPipe())
        if (!active.compareAndSet(null, operation)) { operation.close(); return null }
        val completion = DumpCompletion(2) { active.compareAndSet(operation, null) }
        try {
            pool.execute {
                try {
                    val bytes = ByteArrayOutputStream(minOf(maxBytes, 64 * 1024))
                    ParcelFileDescriptor.AutoCloseInputStream(operation.pipe[0]).use { input ->
                        val buffer = ByteArray(8192)
                        while (true) {
                            val count = input.read(buffer, 0, minOf(buffer.size, maxBytes - bytes.size() + 1))
                            if (count < 0) break
                            if (count == 0) continue
                            if (count > maxBytes - bytes.size()) return@execute
                            bytes.write(buffer, 0, count)
                        }
                    }
                    val decoder = Charsets.UTF_8.newDecoder()
                        .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                    operation.result.offer(Text(decoder.decode(ByteBuffer.wrap(bytes.toByteArray())).toString(), bytes.size()))
                } catch (_: Exception) {
                    // Fixed unavailable status is returned by the cache, never arbitrary dump text.
                } finally { completion.taskFinished() }
            }
            pool.execute {
                try {
                    binder.dumpAsync(operation.pipe[1].fileDescriptor, arguments)
                    operation.accepted.set(true)
                } catch (_: Exception) {
                    manager = null
                } finally {
                    runCatching { operation.pipe[1].close() }
                    completion.taskFinished()
                }
            }
            val remaining = deadlineNanos - System.nanoTime()
            if (remaining <= 0) return null
            val result = operation.result.poll(remaining, TimeUnit.NANOSECONDS) ?: return null
            // Completion publishes BOTH tasks' results and clears active before a second
            // dump may begin. A zero task counter alone does not publish that cleanup.
            return result.takeIf { completion.awaitUntil(deadlineNanos) && operation.accepted.get() }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            return null
        } finally { operation.close() }
    }

    private fun dumpMemoryFile(binder: IBinder, arguments: Array<String>, deadlineNanos: Long, maxBytes: Int): Text? {
        val operation = Operation()
        if (!active.compareAndSet(null, operation)) return null
        val completion = DumpCompletion(1) { active.compareAndSet(operation, null) }
        var launched = false
        try {
            pool.execute {
                try {
                    if (closed.get() || System.nanoTime() >= deadlineNanos) return@execute
                    // The worker owns this descriptor. A timeout discards the result without
                    // closing the FD while Binder may be duplicating it for the remote writer.
                    createBoundedMemoryFile(maxBytes).use { memory ->
                        val descriptor = memory.fileDescriptor
                        val kind = when (arguments.singleOrNull()) {
                            "visible" -> 1L
                            "displays" -> 2L
                            "windows" -> 3L
                            else -> 0L
                        }
                        val started = SystemClock.elapsedRealtimeNanos()
                        binder.dump(descriptor, arguments)
                        if (kind != 0L) recordTiming(started, SystemClock.elapsedRealtimeNanos(), kind)
                        if (closed.get() || System.nanoTime() >= deadlineNanos) return@execute
                        // WMS writes through a Binder duplicate of the same open file description.
                        val length = Os.lseek(descriptor, 0L, OsConstants.SEEK_CUR)
                        if (length !in 1L..maxBytes.toLong()) return@execute
                        val text = memoryReader.read(length.toInt()) { bytes, offset, size ->
                            if (closed.get() || System.nanoTime() >= deadlineNanos) -1
                            else Os.pread(descriptor, bytes, offset, size, offset.toLong())
                        }
                        operation.result.offer(Text(text, length.toInt()))
                    }
                } catch (_: LinkageError) {
                    // If the runtime lacks memfd support, the next refresh uses the pipe.
                } catch (_: Exception) {
                    manager = null
                } finally {
                    completion.taskFinished()
                }
            }
            launched = true
            if (!completion.awaitUntil(deadlineNanos) || System.nanoTime() > deadlineNanos) return null
            return operation.result.poll()
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            return null
        } finally {
            if (!launched) completion.taskFinished()
        }
    }

    private fun createBoundedMemoryFile(maxBytes: Int): ParcelFileDescriptor {
        // Binder's FastPrintWriter emits 8 KiB blocks. Leave that much beyond the logical
        // limit so a rejected write at the sealed boundary is still detected by the offset.
        val pageSize = Os.sysconf(OsConstants._SC_PAGESIZE)
        check(pageSize in 4096L..65536L)
        val reserved = ((maxBytes + BINDER_DUMP_WRITE_BUFFER_BYTES + pageSize - 1L) / pageSize) * pageSize
        val descriptor = Os.memfd_create("uwu-window-dump", OsConstants.MFD_CLOEXEC or MFD_ALLOW_SEALING)
        try {
            Os.ftruncate(descriptor, reserved)
            Os.fcntlInt(descriptor, F_ADD_SEALS, FIXED_LENGTH_SEALS)
            check((Os.fcntlInt(descriptor, F_GET_SEALS, 0) and FIXED_LENGTH_SEALS) == FIXED_LENGTH_SEALS)
            return ParcelFileDescriptor.dup(descriptor)
        } finally {
            runCatching { Os.close(descriptor) }
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        active.get()?.close()
        pool.shutdownNow()
    }

    private companion object {
        // Linux UAPI values from linux/memfd.h and linux/fcntl.h.
        const val MFD_ALLOW_SEALING = 0x0002
        const val F_ADD_SEALS = 1033
        const val F_GET_SEALS = 1034
        const val FIXED_LENGTH_SEALS = 0x0007 // SEAL | SHRINK | GROW
        const val BINDER_DUMP_WRITE_BUFFER_BYTES = 8192L
        const val TIMING_CAPACITY = 256
        const val TIMING_FIELDS = 3
    }
}

package dev.uwumouse.windowcontext

import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction

/** Single-owner scratch for the synchronous WMS reader. No decoded metadata is cached here. */
internal class WindowDumpBuffer {
    private val decoder = Charsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)

    private class Storage(size: Int) {
        val bytes = ByteArray(size)
        val chars = CharArray(size)
    }
    private var shared: Storage? = null

    // Only one operation owns the reader until its completion (even after a timeout).
    // Bound persistent storage independently of the caller's hard dump size limit.
    fun read(length: Int, readAt: (ByteArray, Int, Int) -> Int): String {
        require(length > 0)
        val storage = if (length > MAX_REUSABLE_BYTES) Storage(length) else {
            shared?.takeIf { it.bytes.size >= length } ?: Storage(
                minOf(MAX_REUSABLE_BYTES, Integer.highestOneBit(length - 1).let { maxOf(1, it * 2) })
            ).also { shared = it }
        }
        try {
            var offset = 0
            while (offset < length) {
                val remaining = length - offset
                val count = readAt(storage.bytes, offset, remaining)
                check(count in 1..remaining) { "Incomplete window dump" }
                offset += count
            }
            // Each UTF-8 byte yields at most one UTF-16 code unit. Decode strictly
            // even beyond the inventory footer, preserving malformed-input rejection.
            val source = ByteBuffer.wrap(storage.bytes, 0, length)
            val target = CharBuffer.wrap(storage.chars, 0, length)
            decoder.reset()
            val result = decoder.decode(source, target, true)
            if (!result.isUnderflow) result.throwException()
            val flushed = decoder.flush(target)
            if (!flushed.isUnderflow) flushed.throwException()
            check(!source.hasRemaining())
            return storage.chars.concatToString(0, target.position())
        } finally {
            storage.bytes.fill(0, 0, length)
            storage.chars.fill('\u0000', 0, length)
        }
    }

    private companion object {
        const val MAX_REUSABLE_BYTES = 512 * 1024
    }
}

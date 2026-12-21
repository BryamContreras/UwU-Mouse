package dev.uwumouse.windowcontext

import org.junit.Assert.*
import org.junit.Test
import java.nio.charset.MalformedInputException

class WindowDumpBufferTest {
    private val reader = WindowDumpBuffer()

    private fun read(bytes: ByteArray, step: Int = bytes.size): String =
        reader.read(bytes.size) { target, offset, remaining ->
            val count = minOf(step, remaining)
            bytes.copyInto(target, offset, offset, offset + count)
            count
        }

    @Test fun partialReadsDoNotSplitUnicodeOrLeakThePreviousDocument() {
        val large = "\uFEFFTexto de ventana 🐭\r\n".repeat(4300)
        val first = read(large.toByteArray(), 13)
        assertEquals("á", read("á".toByteArray(), 1))
        assertEquals(large, first)
        assertEquals("z", read(byteArrayOf(122)))
    }

    @Test fun invalidSuffixAndTruncatedUnicodeFailAndNextReadRecovers() {
        val prefix = ("mTopFocusedDisplayId=0\n" + "a".repeat(100000)).toByteArray()
        for (invalid in listOf(byteArrayOf(0xE2.toByte()), byteArrayOf(0xC0.toByte(), 0x80.toByte()))) {
            assertThrows(MalformedInputException::class.java) { read(prefix + invalid) }
            assertEquals("ok", read("ok".toByteArray()))
        }
    }

    @Test fun scratchIsClearedOnSuccessAndFailureAndOversizeIsNeverRetained() {
        lateinit var original: ByteArray
        reader.read(200) { bytes, _, length -> original=bytes; bytes.fill(35,0,length);length }
        assertTrue(original.all { it == 0.toByte() })
        assertThrows(IllegalStateException::class.java) {
            reader.read(100) { bytes, _, length ->
                assertSame(original, bytes)
                bytes.fill(45,0,length)
                -1
            }
        }
        assertTrue(original.all { it == 0.toByte() })
        val big = "😀".repeat(150000)
        assertEquals(big, read(big.toByteArray()))
        reader.read(2) { bytes, _, length -> assertSame(original,bytes); length }
    }

    @Test fun incompleteOrOverlongReadsAreRejected() {
        for (count in listOf(0, -1, 5)) {
            assertThrows(IllegalStateException::class.java) { reader.read(4) { _,_,_ -> count } }
        }
        assertThrows(IllegalArgumentException::class.java) { reader.read(0) { _,_,_ -> 0 } }
    }
}

package dev.uwumouse.app.backend

import dev.uwumouse.app.engine.TouchComposer
import dev.uwumouse.app.engine.TouchFrame
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.OutputStream
import org.junit.Assert.*
import org.junit.Test

class WorkerTouchExchangeTest {
    private val frame=TouchFrame(TouchComposer.MOVE,11,12,intArrayOf(0,9),floatArrayOf(25f,1200f),floatArrayOf(80f,-50f))

    private fun reply(generation:Long=7,session:Long=13,result:Int=WorkerTouchReply.ACCEPTED.code,
                      frameworkStart:Long=14,frameworkEnd:Long=17):ByteArray =
        ByteArrayOutputStream().also { bytes -> DataOutputStream(bytes).use {
            it.writeInt(InjectionWorkerMain.MAGIC);it.writeLong(generation);it.writeLong(session)
            it.writeByte(result);it.writeLong(frameworkStart);it.writeLong(frameworkEnd)
        } }.toByteArray()

    @Test fun nextFocusWorkRunsAfterCompleteFlushAndBeforeReadingCurrentAck() {
        val order=ArrayList<String>()
        val bytes=ByteArrayOutputStream()
        var writes=0
        val output=DataOutputStream(object:OutputStream() {
            override fun write(value:Int) { writes++;bytes.write(value) }
            override fun write(values:ByteArray,offset:Int,length:Int) { writes++;bytes.write(values,offset,length) }
            override fun flush() { order.add("flushed") }
        })
        val input=DataInputStream(object:ByteArrayInputStream(reply()) {
            override fun read():Int { order.add("ack");return super.read() }
            override fun read(b:ByteArray,off:Int,len:Int):Int {
                order.add("ack")
                return super.read(b,off,len)
            }
        })
        assertEquals(WorkerTouchReply.ACCEPTED,WorkerConnection.exchangeTouch(input,output,7,13,frame,2560,1440,1,0) {
            order.add("focus")
            assertEquals(listOf("flushed","focus"),order)
            assertEquals(1,writes)
            val command=DataInputStream(ByteArrayInputStream(bytes.toByteArray()))
            assertEquals(InjectionWorkerMain.MAGIC,command.readInt());assertEquals(7L,command.readLong())
            assertEquals(13L,command.readLong());assertEquals(1,command.readInt());assertEquals(0,command.readInt())
            assertEquals(TouchComposer.MOVE,command.readInt());assertEquals(11L,command.readLong());assertEquals(12L,command.readLong())
            assertEquals(2560,command.readInt());assertEquals(1440,command.readInt());assertEquals(2,command.readInt())
            for(index in frame.ids.indices) {
                assertEquals(frame.ids[index],command.readInt());assertEquals(frame.xs[index],command.readFloat(),0f)
                assertEquals(frame.ys[index],command.readFloat(),0f)
            }
            assertEquals(-1,command.read())
        })
        assertTrue(order.indexOf("focus")<order.indexOf("ack"))
        assertEquals(-1,input.read())
    }

    @Test fun fragmentedAckNeverUsesStaleCommandBytesOrConsumesFollowingResponse() {
        val full=reply()
        val command=java.nio.ByteBuffer.allocate(180)
        val out=DataOutputStream(ByteArrayOutputStream())
        val timing=WorkerConnection.TouchTiming()
        val second=reply(result=WorkerTouchReply.ANDROID_REJECTED.code,frameworkStart=24,frameworkEnd=29)
        val source=DataInputStream(object:ByteArrayInputStream(full+second) {
            override fun read(b:ByteArray,off:Int,len:Int)=super.read(b,off,minOf(3,len))
        })
        fun exchange(input:DataInputStream)=
            WorkerConnection.exchangeTouch(input,out,7,13,frame,2560,1440,1,0,command,timing)
        assertEquals(WorkerTouchReply.ACCEPTED,exchange(source))
        assertEquals(second.size,source.available())
        assertEquals(17L,timing.frameworkEndNanos)
        assertEquals(WorkerTouchReply.ANDROID_REJECTED,exchange(source))
        assertEquals(0,source.available())
        for(length in full.indices) {
            assertThrows(EOFException::class.java) {
                exchange(DataInputStream(ByteArrayInputStream(full,0,length)))
            }
            assertEquals(24L,timing.frameworkStartNanos)
            assertEquals(29L,timing.frameworkEndNanos)
        }
    }

    @Test fun wrongGenerationOrSessionCannotAcknowledgeTheAttempt() {
        for(response in listOf(reply(generation=8),reply(session=14))) {
            assertThrows(IllegalStateException::class.java) {
                WorkerConnection.exchangeTouch(DataInputStream(ByteArrayInputStream(response)),
                    DataOutputStream(ByteArrayOutputStream()),7,13,frame,2560,1440,1,0)
            }
        }
    }

    @Test fun explicitRejectionIsReturnedAndMissingAckRemainsAnException() {
        for(result in WorkerTouchReply.entries) {
            assertEquals(result,WorkerConnection.exchangeTouch(DataInputStream(ByteArrayInputStream(reply(result=result.code))),
                DataOutputStream(ByteArrayOutputStream()),7,13,frame,2560,1440,1,0))
        }
        assertThrows(IllegalStateException::class.java) {
            WorkerConnection.exchangeTouch(DataInputStream(ByteArrayInputStream(reply(result=127))),
                DataOutputStream(ByteArrayOutputStream()),7,13,frame,2560,1440,1,0)
        }
        val truncated=reply().copyOf(21)
        assertThrows(EOFException::class.java) {
            WorkerConnection.exchangeTouch(DataInputStream(ByteArrayInputStream(truncated)),
                DataOutputStream(ByteArrayOutputStream()),7,13,frame,2560,1440,1,0)
        }
    }

    @Test fun workerTimingIsPublishedAfterTheCompleteAck() {
        val timing=WorkerConnection.TouchTiming()
        val output=DataOutputStream(ByteArrayOutputStream())
        val response=reply(frameworkStart=2_010_000_000L,frameworkEnd=2_014_200_000L)
        assertEquals(WorkerTouchReply.ACCEPTED,WorkerConnection.exchangeTouch(DataInputStream(ByteArrayInputStream(response)),
            output,7,13,frame,2560,1440,1,0,timing=timing))
        assertEquals(2_010_000_000L,timing.frameworkStartNanos)
        assertEquals(2_014_200_000L,timing.frameworkEndNanos)

        val truncated=reply(frameworkStart=3_010_000_000L).dropLast(1).toByteArray()
        assertThrows(EOFException::class.java) {
            WorkerConnection.exchangeTouch(DataInputStream(ByteArrayInputStream(truncated)),
                output,7,13,frame,2560,1440,1,0,timing=timing)
        }
        assertEquals(2_010_000_000L,timing.frameworkStartNanos)
        assertEquals(2_014_200_000L,timing.frameworkEndNanos)
    }

    @Test fun packedBufferDoesNotLeakThePreviousLongerCommand() {
        val command=java.nio.ByteBuffer.allocate(180)
        val bytes=ByteArrayOutputStream()
        val input=DataInputStream(ByteArrayInputStream(reply()+reply()))
        val output=DataOutputStream(bytes)
        WorkerConnection.exchangeTouch(input,output,7,13,frame,2560,1440,1,0,command)
        bytes.reset()
        val single=TouchFrame(TouchComposer.MOVE,11,13,intArrayOf(9),floatArrayOf(500f),floatArrayOf(400f))
        WorkerConnection.exchangeTouch(input,output,7,13,single,2560,1440,1,0,command)
        assertEquals(72,bytes.size())
        val serialized=DataInputStream(ByteArrayInputStream(bytes.toByteArray()))
        assertEquals(60,serialized.skipBytes(60))
        assertEquals(9,serialized.readInt())
        assertEquals(500f,serialized.readFloat(),0f)
        assertEquals(400f,serialized.readFloat(),0f)
        assertEquals(-1,serialized.read())
    }

    @Test fun commandWriteFailureNeverRunsTheNextFocusWorkOrConsumesAnAck() {
        var focus=false
        val input=DataInputStream(ByteArrayInputStream(reply()))
        val output=DataOutputStream(object:OutputStream() {
            override fun write(value:Int) { throw java.io.IOException("closed worker pipe") }
        })
        assertThrows(java.io.IOException::class.java) {
            WorkerConnection.exchangeTouch(input,output,7,13,frame,2560,1440,1,0) { focus=true }
        }
        assertFalse(focus)
        assertEquals(InjectionWorkerMain.MAGIC,input.readInt())
    }
}

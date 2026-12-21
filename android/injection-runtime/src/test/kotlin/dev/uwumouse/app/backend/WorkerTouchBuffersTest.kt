package dev.uwumouse.app.backend

import dev.uwumouse.app.engine.TouchComposer
import dev.uwumouse.app.engine.TouchFrame
import org.junit.Assert.*
import org.junit.Test

class WorkerTouchBuffersTest {
    private fun WorkerTouchBuffers.Buffer.frame(x:Float,time:Long):TouchFrame {
        ids[0]=9
        xs[0]=x
        ys[0]=100f
        return TouchFrame(TouchComposer.MOVE,10,time,ids,xs,ys)
    }

    @Test fun decoderRetainsBothCandidatesAndReusesReleasedStorage() {
        val pool=WorkerTouchBuffers()
        val first=pool.next(1,null,null)
        val admitted=first.frame(500f,11)
        val second=pool.next(1,admitted,admitted)
        val possible=second.frame(600f,12)
        assertNotSame(first,second)

        val third=pool.next(1,possible,admitted)
        val newest=third.frame(700f,13)
        assertNotSame(first,third)
        assertNotSame(second,third)
        assertEquals(500f,admitted.xs[0],0f)
        assertEquals(600f,possible.xs[0],0f)

        assertSame(first,pool.next(1,newest,newest))
        assertEquals(2,pool.next(2,newest,newest).ids.size)
    }
}

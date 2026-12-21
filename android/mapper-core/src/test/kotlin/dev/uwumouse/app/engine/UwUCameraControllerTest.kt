package dev.uwumouse.app.engine

import org.junit.Assert.*
import org.junit.Test

class UwUCameraControllerTest {
    @Test fun genericCameraWithoutAContactNeedsNoIdleWakeupsOrClockReads() {
        var now=1000L
        var clockReads=0
        val composer=TouchComposer({now},{true},continuousCamera=true)
        val geometry=MappingGeometry(1000f,2000f)
        val controller=UwUCameraController(composer,geometry,
            UwUCameraPolicy(false,AimBounds(50f,50f,950f,1950f),2000f),{ clockReads++;now })
        controller.activate()
        val readsAfterActivation=clockReads
        repeat(10_000) {
            now+=350L
            assertNull(controller.nextWakeupDelayMillis)
            assertTrue(controller.dispatchTimers())
        }
        assertEquals(readsAfterActivation,clockReads)
        assertEquals(0,composer.activeCount)
    }

    @Test fun freeFireMotionAndTimerQueriesDoNotReadAnUnusedIdleClock() {
        var idleClockReads=0
        var deliveryClockReads=0
        val frames=mutableListOf<TouchFrame>()
        val composer=TouchComposer({ deliveryClockReads++;1000L },{ frames+=it;true },continuousCamera=true)
        val geometry=MappingGeometry(2560f,1440f)
        val controller=UwUCameraController(composer,geometry,
            UwUCameraPolicy(true,AimBounds(0f,0f,2560f,1440f),2560f),{ idleClockReads++;1000L })
        controller.activate()
        repeat(1000) {
            assertTrue(controller.motion(.25f,-.5f))
            assertTrue(controller.dispatchTimers())
            assertNull(controller.nextWakeupDelayMillis)
        }
        assertEquals(0,idleClockReads)
        assertTrue(deliveryClockReads>0)
        assertEquals(1001,frames.size) // One admitted DOWN plus every motion, including the first.
    }

    private class Harness(
        freeFire:Boolean=false,
        val geometry:MappingGeometry=MappingGeometry(1000f,2000f),
    ) {
        var now=1000L
        var rejectUp=false
        var rejectDown=false
        var rejectMove=false
        var rejectCancel=false
        val frames=mutableListOf<TouchFrame>()
        val composer=TouchComposer({now},{ frame ->
            frames+=frame
            when(frame.action and 255) {
                TouchComposer.UP,TouchComposer.POINTER_UP -> !rejectUp
                TouchComposer.DOWN,TouchComposer.POINTER_DOWN -> !rejectDown
                TouchComposer.MOVE -> !rejectMove
                TouchComposer.CANCEL -> !rejectCancel
                else -> true
            }
        },continuousCamera=true)
        val controller=UwUCameraController(composer,geometry,
            UwUCameraPolicy(freeFire,AimBounds(50f,50f,950f,1950f),maxOf(geometry.width,geometry.height)),{now}).apply { activate() }
        fun camera():Contact=composer.snapshot().single { it.owner==MappingEngine.CAMERA_OWNER }
        fun startAtAnchor() {
            assertTrue(controller.motion(1f,0f))
            assertTrue(controller.motion(-1f,0f))
        }
    }

    @Test fun freeFireBatchedReversalDeliversTheTurningPointAndTheOriginalEndpoint() {
        val directions=listOf(24f to 0f,-24f to 0f,0f to 24f,0f to -24f,24f to -24f)
        for((dx,dy) in directions) {
            val h=Harness(freeFire=true)
            assertTrue(h.composer.beginMoveBatch())
            repeat(8) { assertTrue(h.controller.motion(dx,dy)) }
            val turn=h.camera()
            assertEquals(listOf(TouchComposer.DOWN),h.frames.map { it.action })
            repeat(8) { assertTrue(h.controller.motion(-dx,-dy)) }
            assertTrue(h.composer.endMoveBatch())
            assertEquals(listOf(TouchComposer.DOWN,TouchComposer.MOVE,TouchComposer.MOVE),h.frames.map { it.action })
            val (down,turningFrame,returned)=h.frames
            assertEquals(turn.x,turningFrame.xs.single(),0f)
            assertEquals(turn.y,turningFrame.ys.single(),0f)
            assertArrayEquals(down.xs,returned.xs,0f)
            assertArrayEquals(down.ys,returned.ys,0f)
            assertTrue(h.frames.all { it.ids.single()==turn.id && it.downTime==down.downTime })
            assertEquals(1L,h.composer.cameraTurnCheckpoints)
        }
    }

    @Test fun fineReturnPreservesTheActualPeakAndTheDownAtLowSensitivity() {
        for(direction in listOf(-1f,1f)) {
            val h=Harness(true,MappingGeometry(2316f,1080f,sensitivityX=.05f,sensitivityY=.05f))
            assertTrue(h.composer.beginMoveBatch())
            repeat(40) { assertTrue(h.controller.motion(direction,direction)) }
            val peak=h.camera()
            repeat(40) { assertTrue(h.controller.motion(-direction,-direction)) }
            assertTrue(h.composer.endMoveBatch())
            assertEquals(listOf(TouchComposer.DOWN,TouchComposer.MOVE,TouchComposer.MOVE),h.frames.map { it.action })
            assertEquals(peak.x,h.frames[1].xs.single(),0f)
            assertEquals(peak.y,h.frames[1].ys.single(),0f)
            assertArrayEquals(h.frames.first().xs,h.frames.last().xs,0f)
            assertArrayEquals(h.frames.first().ys,h.frames.last().ys,0f)
        }
    }

    @Test fun fineNoiseCannotSpendTheCheckpointOrSurviveAnExplicitFlush() {
        val h=Harness(true)
        assertTrue(h.composer.beginMoveBatch())
        assertTrue(h.controller.motion(0f,10f))
        repeat(10) {
            assertTrue(h.controller.motion(0f,-.125f))
            assertTrue(h.controller.motion(0f,.125f))
        }
        assertTrue(h.controller.motion(0f,-.125f))
        val endpoint=h.camera()
        assertTrue(h.composer.flushMoveBatch())
        assertEquals(endpoint.y,h.frames.last().ys.single(),0f)
        assertTrue(h.controller.motion(0f,-.125f))
        assertTrue(h.composer.endMoveBatch())
        assertEquals(0L,h.composer.cameraTurnCheckpoints)
        assertEquals(3,h.frames.size)
    }

    @Test fun joystickMovementBetweenFineCameraSamplesKeepsThePeakAndTheLatestStickPosition() {
        val h=Harness(true)
        assertTrue(h.composer.begin("joystick",200f,400f))
        assertTrue(h.composer.beginMoveBatch())
        assertTrue(h.controller.motion(0f,8f))
        val peak=h.camera()
        repeat(4) { step ->
            assertTrue(h.controller.motion(0f,-.125f))
            assertTrue(h.composer.move("joystick",201f+step,400f))
        }
        assertTrue(h.composer.endMoveBatch())
        val moves=h.frames.filter { it.action==TouchComposer.MOVE }
        assertEquals(2,moves.size)
        assertEquals(peak.y,moves.first().ys.last(),0f)
        assertEquals(204f,moves.last().xs.first(),0f)
        assertEquals(h.camera().y,moves.last().ys.last(),0f)
    }

    @Test fun fineReversalCancellationUsesThePeakEvenWithHeldContacts() {
        val h=Harness(true)
        assertTrue(h.composer.begin("joystick",200f,400f))
        assertTrue(h.composer.beginMoveBatch())
        assertTrue(h.controller.motion(0f,8f))
        val peak=h.camera()
        assertTrue(h.controller.motion(0f,-.125f))
        h.rejectMove=true
        assertFalse(h.controller.motion(0f,-.125f))
        val cancel=h.frames.last()
        assertEquals(TouchComposer.CANCEL,cancel.action)
        assertArrayEquals(floatArrayOf(400f,peak.y),cancel.ys,0f)
        assertTrue(h.composer.paused)
    }

    @Test fun freeFireMonotonicMotionAndMinorSteeringNoiseKeepOneMovePerDrain() {
        val h=Harness(freeFire=true)
        for(withNoise in listOf(false,true)) {
            assertTrue(h.composer.beginMoveBatch())
            val before=h.frames.count { it.action==TouchComposer.MOVE }
            repeat(64) { index ->
                val wobble=if(!withNoise) 0f else if(index%2==0) .05f else -.05f
                assertTrue(h.controller.motion(wobble,6f))
            }
            assertTrue(h.composer.endMoveBatch())
            assertEquals(before+1,h.frames.count { it.action==TouchComposer.MOVE })
        }
        assertEquals(0L,h.composer.cameraTurnCheckpoints)
    }

    @Test fun freeFireRapidAlternationCanAddOnlyOneMovePerDrain() {
        val h=Harness(freeFire=true)
        for(drain in 1..2) {
            val before=h.frames.count { it.action==TouchComposer.MOVE }
            assertTrue(h.composer.beginMoveBatch())
            repeat(64) { assertTrue(h.controller.motion(if(it%2==0) 8f else -8f,0f)) }
            assertTrue(h.composer.endMoveBatch())
            assertEquals(before+2,h.frames.count { it.action==TouchComposer.MOVE })
            assertEquals(drain.toLong(),h.composer.cameraTurnCheckpoints)
        }
    }

    @Test fun freeFireTurnCheckpointKeepsHeldContactsAndDiscardDoesNotReplayPendingMotion() {
        val h=Harness(freeFire=true)
        assertTrue(h.composer.begin("joystick",300f,700f))
        assertTrue(h.composer.begin("fire",900f,900f))
        val held=h.composer.snapshot()
        assertTrue(h.composer.beginMoveBatch())
        assertTrue(h.controller.motion(16f,8f))
        val turn=h.camera()
        assertTrue(h.controller.motion(-16f,-8f))
        val checkpoint=h.frames.last()
        assertEquals(TouchComposer.MOVE,checkpoint.action)
        val cameraIndex=checkpoint.ids.indexOf(turn.id)
        assertEquals(turn.x,checkpoint.xs[cameraIndex],0f)
        assertEquals(turn.y,checkpoint.ys[cameraIndex],0f)
        for(contact in held) {
            val index=checkpoint.ids.indexOf(contact.id)
            assertEquals(contact.x,checkpoint.xs[index],0f)
            assertEquals(contact.y,checkpoint.ys[index],0f)
        }
        h.composer.discardMoveBatch()
        assertEquals(held+turn,h.composer.snapshot())
        assertTrue(h.composer.endMoveBatch())
        assertEquals(checkpoint,h.frames.last())
        assertTrue(h.composer.cancelAll())
        assertArrayEquals(checkpoint.ids,h.frames.last().ids)
        assertArrayEquals(checkpoint.xs,h.frames.last().xs,0f)
        assertArrayEquals(checkpoint.ys,h.frames.last().ys,0f)
    }

    @Test fun rejectedTurnCheckpointCancelsAndNeverSubmitsTheReturnSample() {
        for(rejectCancel in listOf(false,true)) {
            val h=Harness(freeFire=true)
            assertTrue(h.composer.beginMoveBatch())
            assertTrue(h.controller.motion(16f,8f))
            h.rejectMove=true
            h.rejectCancel=rejectCancel
            assertFalse(h.controller.motion(-16f,-8f))
            assertEquals(listOf(TouchComposer.DOWN,TouchComposer.MOVE,TouchComposer.CANCEL),h.frames.map { it.action })
            assertEquals(rejectCancel,h.composer.releaseUnverified)
            assertEquals(0L,h.composer.cameraTurnCheckpoints)
            assertFalse(h.composer.endMoveBatch())
            assertFalse(h.controller.motion(-16f,-8f))
            assertEquals(3,h.frames.size)
        }
    }

    @Test fun syntheticMotionDoesNotSpendThePhysicalTurnCheckpoint() {
        val h=Harness(freeFire=true)
        h.startAtAnchor()
        val before=h.frames.size
        assertTrue(h.composer.beginMoveBatch())
        assertTrue(h.controller.motion(0f,16f))
        assertTrue(h.controller.syntheticMotion(-16f*h.geometry.sensitivityY))
        assertTrue(h.composer.endMoveBatch())
        assertEquals(before,h.frames.size)
        assertEquals(0L,h.composer.cameraTurnCheckpoints)
    }

    @Test fun genericFirstOvershootOnlyCreatesFingerThenUsesIndependentLinearGainAndInversion() {
        val h=Harness(geometry=MappingGeometry(1000f,2000f,sensitivityX=.7f,sensitivityY=.35f,invertY=true))
        assertTrue(h.frames.isEmpty())
        assertTrue(h.controller.motion(400f,200f))
        assertEquals(listOf(TouchComposer.DOWN),h.frames.map { it.action })
        assertEquals(690f,h.camera().x,0f);assertEquals(860f,h.camera().y,0f)
        assertTrue(h.controller.motion(10f,20f))
        assertEquals(697f,h.camera().x,0f);assertEquals(853f,h.camera().y,0f)
        assertEquals(9,h.camera().id)
        assertEquals(0L,h.controller.restarts)
    }

    @Test fun genericColdFlickReturnsToDownEvenWhenBothReportsShareOneDrain() {
        for(gain in listOf(.05f,.7f,1f,3.25f)) for(batched in listOf(false,true)) {
            val h=Harness(geometry=MappingGeometry(1000f,2000f,sensitivityX=gain,sensitivityY=.35f,invertY=true))
            if(batched) assertTrue(h.composer.beginMoveBatch())
            assertTrue(h.controller.motion(30f,20f))
            assertTrue(h.controller.motion(-30f,-20f))
            if(batched) assertTrue(h.composer.endMoveBatch())
            assertEquals(listOf(TouchComposer.DOWN,TouchComposer.MOVE,TouchComposer.MOVE),h.frames.map { it.action })
            val (down,peak,returned)=h.frames
            assertEquals(690f+30f*gain,peak.xs.single(),0f)
            assertEquals(853f,peak.ys.single(),0f)
            assertArrayEquals(down.xs,returned.xs,0f)
            assertArrayEquals(down.ys,returned.ys,0f)
            assertEquals(0L,h.controller.restarts)
        }
    }

    @Test fun genericColdDownFailureAndSyntheticStartDoNotSendPhysicalMotion() {
        val failed=Harness()
        failed.rejectDown=true
        assertFalse(failed.controller.motion(10f,-20f))
        assertFalse(failed.frames.any { it.action==TouchComposer.MOVE })
        val synthetic=Harness()
        assertTrue(synthetic.controller.syntheticMotion(12f))
        assertEquals(listOf(TouchComposer.DOWN),synthetic.frames.map { it.action })
        assertTrue(synthetic.controller.syntheticMotion(12f))
        assertEquals(872f,synthetic.camera().y,0f)
    }

    @Test fun edgeReleaseDiscardsOverflowAndReversedCooldownAndSchedulesDownWithoutNewInput() {
        val h=Harness()
        assertTrue(h.controller.motion(1f,0f))
        assertTrue(h.controller.motion(500f,0f))
        val up=h.frames.last()
        assertEquals(TouchComposer.UP,up.action)
        assertEquals(1191f,up.xs.single(),0f)
        assertTrue(h.composer.snapshot().isEmpty())
        assertEquals(1L,h.controller.restarts)
        h.now=1005L
        assertTrue(h.controller.motion(77f,20f))
        assertEquals(10L,h.controller.nextWakeupDelayMillis)
        h.now=1014L
        assertTrue(h.controller.motion(-200f,-20f))
        assertEquals(listOf(TouchComposer.DOWN,TouchComposer.MOVE,TouchComposer.UP),h.frames.map { it.action })
        h.now=1015L
        assertTrue(h.controller.dispatchTimers())
        assertEquals(TouchComposer.DOWN,h.frames.last().action)
        assertEquals(690f,h.camera().x,0f);assertEquals(860f,h.camera().y,0f)
        assertTrue(h.controller.motion(3f,-2f))
        assertEquals(693f,h.camera().x,0f);assertEquals(858f,h.camera().y,0f)
    }

    @Test fun edgeRestartPreservesFreshMotionOnlyWithAContinuingReport() {
        for(useTimer in listOf(false,true)) {
            val h=Harness()
            assertTrue(h.controller.motion(250f,0f))
            assertTrue(h.controller.motion(12f,0f))
            assertEquals(TouchComposer.UP,h.frames.last().action)
            for(t in listOf(1004L,1008L,1012L)) {
                h.now=t
                assertTrue(h.controller.motion(2f,0f))
                assertTrue(h.composer.snapshot().isEmpty())
            }
            if(useTimer) {
                h.now=1015
                assertTrue(h.controller.dispatchTimers())
                assertEquals(690f,h.camera().x,0f)
                assertEquals(TouchComposer.DOWN,h.frames.last().action)
            }
            // Admission may occupy several milliseconds after the 15 ms timer.
            // The first pending report is old, but motion remained continuous.
            h.now=if(useTimer) 1020 else 1016
            assertTrue(h.controller.motion(2f,0f))
            assertEquals(698f,h.camera().x,0f)
            assertTrue(h.controller.motion(-8f,0f))
            assertEquals(690f,h.camera().x,0f)
            assertEquals(1L,h.controller.restarts)
        }
    }

    @Test fun genericOneEdgeRoundTripPreservesNetTravelAcrossRates() {
        for(rate in listOf(125,250,500,1000)) {
            val h=Harness(geometry=MappingGeometry(1000f,2000f,sensitivityX=.7f))
            for(direction in listOf(1f,-1f)) repeat(500) {
                assertTrue(h.controller.dispatchTimers())
                assertTrue(h.controller.motion(direction,0f))
                h.now+=1000/rate
            }
            assertTrue(h.composer.end(MappingEngine.CAMERA_OWNER))
            val edges=h.frames.filter { it.action!=TouchComposer.MOVE }
            assertEquals(listOf(TouchComposer.DOWN,TouchComposer.UP,TouchComposer.DOWN,TouchComposer.UP),
                edges.map { it.action })
            assertTrue(edges[2].eventTime-edges[1].eventTime>=15L)
            val net=edges.chunked(2).sumOf { (down,up) -> up.xs.single().toDouble()-down.xs.single() }
            assertEquals("net displacement at $rate Hz",0.0,net,.0001)
            assertEquals(1L,h.controller.restarts)
        }
    }

    @Test fun staleReversedOversizedOrSyntheticRestartCannotMoveTheFreshFinger() {
        for(case in listOf("stale","reverse","oversized","synthetic","reset","orthogonal","stopped")) {
            val h=Harness()
            assertTrue(h.controller.motion(250f,0f))
            assertTrue(h.controller.motion(12f,0f))
            h.now=1005
            assertTrue(h.controller.motion(if(case=="oversized") 300f else 8f,0f))
            if(case=="stopped") assertTrue(h.controller.motion(0f,0f))
            if(case=="reset") h.controller.activate()
            h.now=1015
            assertTrue(h.controller.dispatchTimers())
            if(case!="reset") assertEquals(690f,h.camera().x,0f)
            h.now=if(case=="stale") 1020 else 1016
            val dx=when(case) { "reverse" -> -2f; "synthetic","orthogonal" -> 0f; else -> 2f }
            if(case=="synthetic") assertTrue(h.controller.syntheticMotion(2f))
            else assertTrue(h.controller.motion(dx,2f))
            assertEquals(case,690f+dx,h.camera().x,0f)
            assertEquals(case,862f,h.camera().y,0f)
        }
    }

    @Test fun genericIdleRetiresOnlyCameraAfterSevenHundredMillisecondsEvenWhileFireRemainsHeld() {
        val h=Harness()
        assertTrue(h.composer.begin("shoot",850f,1400f,preferredId=0))
        val fire=h.composer.snapshot().single()
        assertTrue(h.controller.motion(1f,0f))
        h.now=1350L
        assertTrue(h.controller.dispatchTimers())
        assertEquals(0L,h.controller.idleRetirements)
        h.now=1700L
        assertTrue(h.controller.dispatchTimers())
        val up=h.frames.last()
        assertEquals(TouchComposer.POINTER_UP,up.action and 255)
        assertEquals(9,up.ids[up.action ushr 8])
        assertEquals(listOf(fire),h.composer.snapshot())
        assertEquals(1L,h.controller.idleRetirements)
        assertEquals(0L,h.controller.restarts)
        assertNull(h.controller.nextWakeupDelayMillis)
    }

    @Test fun cameraRearmsItsOriginalIdleCheckPhaseAfterALongQuietInterval() {
        val h=Harness()
        assertNull(h.controller.nextWakeupDelayMillis)
        h.now=5000L
        assertTrue(h.controller.motion(1f,0f))
        assertEquals(200L,h.controller.nextWakeupDelayMillis)
        h.now=5550L
        assertTrue(h.controller.dispatchTimers())
        assertEquals(1,h.composer.activeCount)
        h.now=5900L
        assertTrue(h.controller.dispatchTimers())
        assertEquals(0,h.composer.activeCount)
        assertNull(h.controller.nextWakeupDelayMillis)
        h.now=20_000L
        assertTrue(h.controller.motion(1f,0f))
        assertEquals(250L,h.controller.nextWakeupDelayMillis)
        assertEquals(1,h.composer.activeCount)
        assertEquals(1L,h.controller.idleRetirements)
    }

    @Test fun anEdgeReleaseWithoutMoreMotionHasNoTimerButCooldownInputStillSchedulesItsDown() {
        val h=Harness()
        assertTrue(h.controller.motion(1f,0f))
        assertTrue(h.controller.motion(500f,0f))
        assertNull(h.controller.nextWakeupDelayMillis)
        h.now=1005L
        assertTrue(h.controller.motion(1f,0f))
        assertEquals(10L,h.controller.nextWakeupDelayMillis)
        h.now=1015L
        assertTrue(h.controller.dispatchTimers())
        assertEquals(1,h.composer.activeCount)
        assertEquals(335L,h.controller.nextWakeupDelayMillis)
    }

    @Test fun zeroOrSubEpsilonMotionRefreshesIdleDeadlineWithoutInjectingMove() {
        val h=Harness()
        assertTrue(h.controller.motion(1f,0f))
        h.now=1350L
        assertTrue(h.controller.dispatchTimers())
        h.now=1699L
        assertTrue(h.controller.motion(.00001f,0f))
        h.now=1700L
        assertTrue(h.controller.dispatchTimers())
        h.now=2050L
        assertTrue(h.controller.dispatchTimers())
        assertEquals(listOf(TouchComposer.DOWN,TouchComposer.MOVE),h.frames.map { it.action })
        h.now=2400L
        assertTrue(h.controller.dispatchTimers())
        assertEquals(1L,h.controller.idleRetirements)
        assertEquals(TouchComposer.UP,h.frames.last().action)
    }

    @Test fun resetCancelsDelayedContactAndPreservesSessionCountersAcrossActivation() {
        val h=Harness()
        assertTrue(h.controller.motion(1f,0f))
        assertTrue(h.controller.motion(500f,0f))
        h.now=1005L
        assertTrue(h.controller.motion(1f,0f))
        assertEquals(10L,h.controller.nextWakeupDelayMillis)
        h.controller.reset()
        h.now=1020L
        assertTrue(h.controller.dispatchTimers())
        assertNull(h.controller.nextWakeupDelayMillis)
        assertTrue(h.composer.snapshot().isEmpty())
        assertEquals(listOf(TouchComposer.DOWN,TouchComposer.MOVE,TouchComposer.UP),h.frames.map { it.action })
        h.controller.activate()
        assertTrue(h.controller.motion(100f,0f))
        assertEquals(690f,h.frames[h.frames.lastIndex-1].xs.single(),0f)
        assertEquals(790f,h.camera().x,0f)
        assertEquals(1L,h.controller.restarts)
    }

    @Test fun freeFireIntegratesStandardCompensationAndOnlyRenewsAtItsCoordinateLimit() {
        val h=Harness(freeFire=true)
        h.startAtAnchor()
        assertTrue(h.controller.motion(1000f,0f))
        // Independent bisection of the standard curve's input integral, reference=2000.
        // A large report integrates along the curve instead of freezing its initial gain.
        assertEquals(1899.716240045f,h.camera().x,.001f)
        assertTrue(h.controller.motion(100f,0f))
        assertEquals(1965.693216334f,h.camera().x,.001f)
        h.now=100_000L
        assertTrue(h.controller.dispatchTimers())
        assertNull(h.controller.nextWakeupDelayMillis)
        assertEquals(0L,h.controller.idleRetirements)
        assertTrue(h.controller.motion(100_000_000f,-100_000_000f))
        assertEquals(666_666f,h.camera().x,0f)
        assertEquals(-666_666f,h.camera().y,0f)
        assertEquals(1L,h.controller.restarts)
    }

    @Test fun freeFireOpposingFlicksReturnExactlyToTheAnchorOnPhoneAndExternalGeometry() {
        for((width,height) in listOf(1080f to 2400f,1920f to 1080f,2560f to 1440f)) {
            for(inverted in listOf(false,true)) {
                val h=Harness(true,MappingGeometry(width,height,sensitivityX=.7f,sensitivityY=.7f,invertX=inverted))
                h.startAtAnchor()
                val anchor=h.camera()
                for(size in listOf(.25f,1f,10f,100f,400f,10_000f)) {
                    assertTrue(h.controller.motion(size,size*.25f))
                    assertTrue(h.controller.motion(-size,-size*.25f))
                    assertEquals("reversal $size on $width x $height",anchor,h.camera())
                }
                assertEquals(0L,h.controller.restarts)
            }
        }
    }

    @Test fun prolongedFreeFireSwipesAndAbruptReturnsMatchTheDownAcrossGainsAndBatchSizes() {
        for(gain in listOf(.01f,.05f,.7f,1f,3.25f,20f)) {
            for(rate in listOf(125,250,500,1000)) {
                val h=Harness(true,MappingGeometry(2316f,1080f,sensitivityX=gain,
                    sensitivityY=gain,invertX=rate==500,invertY=rate==250))
                assertTrue(h.composer.begin("joystick",350f,770f,preferredId=0))
                val held=h.composer.snapshot().single()
                // Eight seconds of unit steps on both axes. Packet grouping varies,
                // and the return is much faster than the outward path.
                val samples=rate*8
                for(direction in listOf(1f,-1f)) {
                    for((step,group) in listOf(1 to 17,40 to 5)) {
                        var left=samples/step
                        val dx=if(step==1) direction else -direction*step
                        while(left>0) {
                            val count=minOf(group,left)
                            assertTrue(h.composer.beginMoveBatch())
                            repeat(count) { assertTrue(h.controller.motion(dx,-dx)) }
                            assertTrue(h.composer.endMoveBatch())
                            left-=count
                        }
                    }
                    val message="gain=$gain rate=$rate direction=$direction"
                    assertEquals(message,h.geometry.cameraX,h.camera().x,0f)
                    assertEquals(message,h.geometry.cameraY,h.camera().y,0f)
                    assertEquals(message,held,h.composer.snapshot().first())
                    assertEquals(message,0L,h.controller.restarts)
                    assertEquals(message,1,h.frames.count { it.action and 255==TouchComposer.POINTER_DOWN })
                }
            }
        }
    }

    @Test fun freeFireS22PairedReportsReturnInTheEmittedFrameAfterEveryReversal() {
        // Replay integer UHID ramps. In particular 1500/1000 alternates one and two counts.
        val ramps=listOf(Triple(48,4,85),Triple(120,4,35),Triple(60,60,8),
            Triple(180,60,32),Triple(1500,1000,3))
        for(gain in listOf(.05f,.7f,.73f,3.25f,20f)) for((total,count,pairs) in ramps) {
            val h=Harness(true,MappingGeometry(3088f,1440f,cameraX=2094.667f,cameraY=618.667f,
                sensitivityX=gain,sensitivityY=gain))
            repeat(pairs) { pair ->
                val sign=if(pair%2==0) 1 else -1
                val firstFrame=h.frames.size
                var index=0
                while(index<2*count) {
                    // Some drains span the change of direction, others finish on the peak.
                    val length=minOf(2*count-index,1+(pair*3+index)%11)
                    assertTrue(h.composer.beginMoveBatch())
                    repeat(length) {
                        val i=index%count
                        val delta=(i+1)*total/count-i*total/count
                        val direction=if(index<count) sign else -sign
                        assertTrue(h.controller.motion((direction*delta).toFloat(),0f))
                        index++
                    }
                    assertTrue(h.composer.endMoveBatch())
                }
                val down=h.frames.first()
                val last=h.frames.last()
                val context="gain=$gain total=$total reports=$count pair=$pair"
                assertEquals(context,TouchComposer.DOWN,down.action)
                assertTrue(context,(firstFrame until h.frames.lastIndex).any { i ->
                    val frame=h.frames[i]
                    frame.action==TouchComposer.MOVE && (frame.xs.single()-down.xs.single())*sign>0
                })
                assertEquals(context,TouchComposer.MOVE,last.action)
                assertArrayEquals(context,down.ids,last.ids)
                assertArrayEquals(context,down.xs,last.xs,0f)
                assertArrayEquals(context,down.ys,last.ys,0f)
            }
            assertEquals(1,h.frames.count { it.action==TouchComposer.DOWN })
            assertEquals(0L,h.controller.restarts)
        }
    }

    @Test fun freeFireColdOpposingFlicksConsumeTheFirstReportAndReturnToTheActualDown() {
        for((width,height) in listOf(1080f to 2400f,1920f to 1080f,2560f to 1440f)) {
            for(inverted in listOf(false,true)) {
                val h=Harness(true,MappingGeometry(width,height,sensitivityX=.7f,sensitivityY=.7f,invertX=inverted))
                assertTrue(h.controller.motion(100f,25f))
                assertEquals(listOf(TouchComposer.DOWN,TouchComposer.MOVE),h.frames.map { it.action })
                val down=h.frames.first()
                val anchor=Contact(MappingEngine.CAMERA_OWNER,9,down.xs.single(),down.ys.single())
                assertNotEquals(anchor,h.camera())
                assertTrue(h.controller.motion(-100f,-25f))
                assertEquals(anchor,h.camera())
                assertEquals(0L,h.controller.restarts)
            }
        }
    }

    @Test fun freeFireColdSingleFlickAndPartitionedReportsReachTheSamePoint() {
        for(batched in listOf(false,true)) {
            val one=Harness(true,MappingGeometry(1920f,1080f,sensitivityX=.7f,sensitivityY=.7f))
            val split=Harness(true,one.geometry)
            if(batched) {
                assertTrue(one.composer.beginMoveBatch())
                assertTrue(split.composer.beginMoveBatch())
            }
            assertTrue(one.controller.motion(400f,-200f))
            repeat(4) { assertTrue(split.controller.motion(100f,-50f)) }
            if(batched) {
                assertTrue(one.composer.endMoveBatch())
                assertTrue(split.composer.endMoveBatch())
            }
            assertEquals(one.camera(),split.camera())
            assertTrue(one.controller.motion(-400f,200f))
            repeat(4) { assertTrue(split.controller.motion(-100f,50f)) }
            assertEquals(one.camera(),split.camera())
            assertEquals(one.geometry.cameraX,one.camera().x,0f)
            assertEquals(one.geometry.cameraY,one.camera().y,0f)
        }
    }

    @Test fun failedColdDownNeverConsumesTheFirstReportAsAMove() {
        val h=Harness(true)
        h.rejectDown=true
        assertFalse(h.controller.motion(400f,200f))
        assertEquals(listOf(TouchComposer.DOWN,TouchComposer.CANCEL),h.frames.map { it.action })
        assertTrue(h.composer.paused)
        assertFalse(h.composer.releaseUnverified)
        assertTrue(h.composer.snapshot().isEmpty())
        h.rejectDown=false
        assertFalse(h.controller.motion(-400f,-200f))
        assertEquals(2,h.frames.size)
    }

    @Test fun freeFireCompensationUsesTheActualDownAnchorAtTheLastDisplayPixel() {
        val h=Harness(true,MappingGeometry(1280f,720f,cameraX=1279.5f,cameraY=719.5f,
            cameraRadiusX=.1f,cameraRadiusY=.1f,sensitivityX=.7f,sensitivityY=.7f))
        h.startAtAnchor()
        val anchor=h.camera()
        assertEquals(1279f,anchor.x,0f)
        assertEquals(719f,anchor.y,0f)
        assertTrue(h.controller.motion(100f,25f))
        assertTrue(h.controller.motion(-100f,-25f))
        assertEquals(anchor,h.camera())
        assertTrue(h.composer.end(MappingEngine.CAMERA_OWNER))
        h.controller.activate()
        h.startAtAnchor()
        assertEquals(anchor,h.camera())
        assertTrue(h.controller.motion(100_000_000f,100_000_000f))
        assertEquals(0L,h.controller.restarts)
        assertTrue(h.controller.motion(1f,1f))
        assertEquals(1L,h.controller.restarts)
        assertTrue(h.camera().x<1282f)
        assertEquals(719.7f,h.camera().y,.0001f)
    }

    @Test fun freeFireLimitRenewalPreservesHeldContactsAndConsumesTheFreshMotion() {
        val h=Harness(true)
        assertTrue(h.composer.begin("joystick",200f,1400f,preferredId=0))
        assertTrue(h.composer.begin("fire",850f,1300f,preferredId=1))
        val ordinary=h.composer.snapshot()
        h.startAtAnchor()
        assertTrue(h.controller.motion(0f,100_000_000f))
        assertEquals(666_666f,h.camera().y,0f)
        val start=h.frames.size
        assertTrue(h.controller.motion(10f,10f))
        val renewal=h.frames.drop(start)
        assertEquals(listOf(TouchComposer.POINTER_UP,TouchComposer.POINTER_DOWN,TouchComposer.MOVE),renewal.map { it.action and 255 })
        assertEquals(9,renewal[0].ids[renewal[0].action ushr 8])
        assertEquals(9,renewal[1].ids[renewal[1].action ushr 8])
        assertEquals(666_666f,renewal[0].ys.last(),0f)
        assertEquals(h.geometry.cameraY,renewal[1].ys.last(),0f)
        assertEquals(h.geometry.cameraY+10f,h.camera().y,0f)
        assertTrue(h.camera().x>h.geometry.cameraX)
        assertEquals(ordinary,h.composer.snapshot().filter { it.owner!=MappingEngine.CAMERA_OWNER })
        assertEquals(1L,h.controller.restarts)
        assertFalse(h.composer.paused)
        assertFalse(h.composer.releaseUnverified)
    }

    @Test fun freeFireHorizontalLimitRenewsForFurtherOutwardInputButReversesWithoutReplay() {
        val h=Harness(true)
        h.startAtAnchor()
        assertTrue(h.controller.motion(100_000_000f,0f))
        assertEquals(666_666f,h.camera().x,0f)
        assertTrue(h.controller.motion(-1f,0f))
        assertTrue(h.controller.motion(-1f,0f))
        assertTrue(h.camera().x<666_666f)
        assertEquals(0L,h.controller.restarts)
        assertTrue(h.controller.motion(100_000_000f,0f))
        assertEquals(666_666f,h.camera().x,0f)
        assertTrue(h.controller.motion(1f,0f))
        assertTrue(h.camera().x>h.geometry.cameraX)
        assertTrue(h.camera().x<h.geometry.cameraX+3f)
        assertEquals(2L,h.controller.restarts)
    }

    @Test fun failedLimitUpNeverAdmitsANewCameraAndRetainsUnverifiedRelease() {
        val h=Harness(true)
        h.startAtAnchor()
        assertTrue(h.controller.motion(0f,100_000_000f))
        val start=h.frames.size
        h.rejectUp=true;h.rejectCancel=true
        assertFalse(h.controller.motion(0f,1f))
        assertTrue(h.composer.paused)
        assertTrue(h.composer.releaseUnverified)
        assertEquals(listOf(TouchComposer.UP,TouchComposer.CANCEL),h.frames.drop(start).map { it.action and 255 })
        assertEquals(0L,h.controller.restarts)
        assertFalse(h.controller.motion(0f,1f))
        assertEquals(1,h.frames.count { it.action==TouchComposer.DOWN })
    }

    @Test fun failedLimitDownStopsBeforeFreshMoveAndActivationClearsTheInputCoordinate() {
        val h=Harness(true)
        h.startAtAnchor()
        assertTrue(h.controller.motion(0f,100_000_000f))
        val start=h.frames.size
        h.rejectDown=true
        assertFalse(h.controller.motion(0f,1f))
        assertTrue(h.composer.paused)
        assertEquals(listOf(TouchComposer.UP,TouchComposer.DOWN,TouchComposer.CANCEL),h.frames.drop(start).map { it.action and 255 })
        assertEquals(0L,h.controller.restarts)
        h.rejectDown=false
        h.composer.acknowledgeBackendReset()
        assertTrue(h.composer.resume())
        h.controller.activate()
        h.startAtAnchor()
        val anchor=h.camera()
        assertTrue(h.controller.motion(100f,0f))
        assertTrue(h.controller.motion(-100f,0f))
        assertEquals(anchor,h.camera())
    }

    @Test fun anchorsAreDeterministicAndSyntheticPixelsBypassPhysicalGain() {
        val generic=Harness()
        assertTrue(generic.controller.motion(1f,0f))
        assertEquals(690f,generic.frames.first().xs.single(),0f)
        assertEquals(691f,generic.camera().x,0f);assertEquals(860f,generic.camera().y,0f)
        assertTrue(generic.composer.end(MappingEngine.CAMERA_OWNER))
        generic.controller.activate()
        assertTrue(generic.controller.motion(1f,0f))
        assertEquals(690f,generic.frames[generic.frames.lastIndex-1].xs.single(),0f)
        assertEquals(691f,generic.camera().x,0f);assertEquals(860f,generic.camera().y,0f)
        val ff=Harness(freeFire=true,geometry=MappingGeometry(1000f,2000f,
            sensitivityX=4f,sensitivityY=3f,invertY=true))
        ff.startAtAnchor()
        assertEquals(690f,ff.camera().x,0f);assertEquals(860f,ff.camera().y,0f)
        assertTrue(ff.controller.syntheticMotion(30f))
        assertEquals(690f,ff.camera().x,0f);assertEquals(890f,ff.camera().y,0f)
    }

    @Test fun rejectedEdgeUpPausesAndNeverSchedulesAnotherDown() {
        val h=Harness()
        assertTrue(h.controller.motion(1f,0f))
        h.rejectUp=true
        assertFalse(h.controller.motion(500f,0f))
        assertTrue(h.composer.paused)
        assertEquals(TouchComposer.CANCEL,h.frames.last().action)
        assertEquals(0L,h.controller.restarts)
        assertNull(h.controller.nextWakeupDelayMillis)
        h.now=2000L
        assertFalse(h.controller.dispatchTimers())
        assertEquals(1,h.frames.count { it.action==TouchComposer.DOWN })
    }

    @Test fun genericExteriorCoordinatesBeyondTransportLimitCancelInsteadOfWrappingOrRecycling() {
        val h=Harness()
        assertTrue(h.controller.motion(1f,0f))
        assertFalse(h.controller.motion(Float.MAX_VALUE,0f))
        assertTrue(h.composer.paused)
        assertEquals("CAMERA_COORDINATE_LIMIT",h.composer.lastError)
        assertTrue(h.composer.snapshot().isEmpty())
        assertEquals(TouchComposer.CANCEL,h.frames.last().action)
        assertEquals(0L,h.controller.restarts)
    }
}

package dev.uwumouse.app.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class TouchCoordinatePolicyTest {
    @Test fun fastPathMatchesTheOriginalAdmissionRuleAtEveryBoundary() {
        val axis = floatArrayOf(Float.NaN, Float.NEGATIVE_INFINITY, Float.POSITIVE_INFINITY,
            -1_000_001f, -1_000_000f, -1f, -0f, 0f, 99f, 100f, 1_000_000f, 1_000_001f)
        val prior = TouchFrame(2, 10, 11, intArrayOf(0,9), floatArrayOf(0f,5f), floatArrayOf(0f,5f))
        for (policy in TouchCoordinatePolicy.entries) for (x in axis) for (y in axis)
            for (action in intArrayOf(0,1,2,3,5,5 or 256,6 or 256)) for (id in intArrayOf(8,9)) {
                val frame = TouchFrame(action, 10, 12, intArrayOf(0,id), floatArrayOf(0f,x), floatArrayOf(0f,y))
                for (previous in listOf(null,prior,prior.copy(downTime=7L),prior.copy(ids=intArrayOf(0,8))))
                    for (recovery in listOf(true,false)) {
                        val continued = action != 0 && action != (5 or 256) && previous?.downTime == 10L &&
                            id in previous.ids
                        val allowed = continued || (recovery && action == 3)
                        val expected = x.isFinite() && y.isFinite() &&
                            ((x >= 0f && y >= 0f && x < 100 && y < 100) ||
                             (policy == TouchCoordinatePolicy.CONTINUOUS_CAMERA_9 && id == 9 && allowed &&
                                x in -1_000_000f..1_000_000f && y in -1_000_000f..1_000_000f))
                        assertEquals(expected,policy.allowsPosition(id,x,y,100,100,allowed))
                        assertEquals(expected,policy.allowsCoordinates(frame,100,100,previous,recovery))
                    }
            }
    }
}

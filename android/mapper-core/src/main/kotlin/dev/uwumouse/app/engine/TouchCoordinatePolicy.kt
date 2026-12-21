package dev.uwumouse.app.engine

/** Immutable per-session capability. Display dimensions always remain the real dimensions. */
enum class TouchCoordinatePolicy {
    STRICT,
    CONTINUOUS_CAMERA_9;

    private fun onDisplay(x:Float,y:Float,width:Int,height:Int):Boolean =
        x>=0f && y>=0f && x<width && y<height

    private fun withinCameraLimit(id:Int,x:Float,y:Float):Boolean =
        this==CONTINUOUS_CAMERA_9 && id==CAMERA_ID &&
            x>=-LIMIT && x<=LIMIT && y>=-LIMIT && y<=LIMIT

    fun allowsPosition(id:Int,x:Float,y:Float,width:Int,height:Int,continuation:Boolean=false):Boolean =
        onDisplay(x,y,width,height) || (continuation && withinCameraLimit(id,x,y))

    /**
     * An outside camera must already belong to this gesture. New DOWN/POINTER_DOWN coordinates
     * remain inside. Only a journal-authorized recovery CANCEL can lack local admitted state.
     */
    fun allowsCoordinates(frame:TouchFrame,width:Int,height:Int,previous:TouchFrame?=null,
                          recoveryCancellation:Boolean=false):Boolean {
        val count=frame.ids.size
        if(count !in 1..10 || frame.xs.size!=count || frame.ys.size!=count) return false
        val action=frame.action and 255
        val actionIndex=frame.action ushr 8
        val sameGesture=previous!=null && previous.downTime==frame.downTime
        val importedCancel=recoveryCancellation && frame.action==TouchComposer.CANCEL
        // Only an off-screen camera needs a lookup in the previous gesture.
        // Both bounded comparisons also reject NaN and either infinity.
        for(index in frame.ids.indices) {
            val x=frame.xs[index]
            val y=frame.ys[index]
            if(onDisplay(x,y,width,height)) continue
            val id=frame.ids[index]
            if(!withinCameraLimit(id,x,y)) return false
            if(importedCancel) continue
            val newPointer=action==TouchComposer.DOWN ||
                (action==TouchComposer.POINTER_DOWN && index==actionIndex)
            if(newPointer || !sameGesture || !previous!!.ids.contains(id)) return false
        }
        return true
    }

    companion object {
        const val CAMERA_ID=9
        const val LIMIT=1_000_000f
    }
}

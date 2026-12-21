package dev.uwumouse.app.editor

import dev.uwumouse.app.profile.CameraSpec
import kotlin.math.roundToInt

/** Editor steps are hundredths of the gain already stored by camera profiles. */
internal object CameraSensitivityScale {
    val minimum = position(CameraSpec.MIN_SENSITIVITY)
    val maximum = position(CameraSpec.MAX_SENSITIVITY)

    fun position(gain: Float): Int = (gain * 100f).roundToInt()
    fun gain(position: Int): Float = position / 100f
}

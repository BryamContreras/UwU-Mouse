package dev.uwumouse.app.editor

import org.junit.Assert.assertEquals
import org.junit.Test

class CameraSensitivityScaleTest {
    @Test fun everyHundredthFromPointZeroOneThroughTwentyIsEditable() {
        assertEquals(1, CameraSensitivityScale.minimum)
        assertEquals(2000, CameraSensitivityScale.maximum)
        for (position in CameraSensitivityScale.minimum..CameraSensitivityScale.maximum) {
            assertEquals(position, CameraSensitivityScale.position(CameraSensitivityScale.gain(position)))
        }
        val start = CameraSensitivityScale.position(.35f)
        assertEquals(.34f, CameraSensitivityScale.gain(start - 1), 0f)
        assertEquals(.36f, CameraSensitivityScale.gain(start + 1), 0f)
    }

    @Test fun importedGainRemainsExactUntilTheUserEdits() {
        var gain = 10.053f
        val current = CameraSensitivityScale.position(gain)
        val slider = SliderValueController(CameraSensitivityScale.minimum, CameraSensitivityScale.maximum,
            current, { gain = CameraSensitivityScale.gain(it) }, {})
        slider.synchronize(current)
        assertEquals(10.053f, gain, 0f)
        slider.step(-1)
        assertEquals(10.04f, gain, 0f)
    }

    @Test fun reopeningWithALoweredGainCanStillRestoreTheLegacyGain() {
        val legacyGain = 10.42f
        var savedGain = legacyGain
        fun openEditor() = SliderValueController(CameraSensitivityScale.minimum, CameraSensitivityScale.maximum,
            CameraSensitivityScale.position(savedGain), { savedGain = CameraSensitivityScale.gain(it) }, {})

        openEditor().dragTo(CameraSensitivityScale.position(.70f))
        assertEquals(.70f, savedGain, 0f)
        openEditor().dragTo(CameraSensitivityScale.position(legacyGain))
        assertEquals(legacyGain, savedGain, 0f)
    }
}

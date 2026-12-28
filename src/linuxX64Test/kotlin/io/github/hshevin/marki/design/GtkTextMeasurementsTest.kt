package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.test.*

class GtkTextMeasurementsTest {
    @Test fun cairoMatrixChangesInvalidateEvenWhenTheLogicalDensityIsUnchanged() {
        offscreen(256, 64) { canvas ->
            val scene = Scene(canvas, Scheme.light.colors(), 1.0, mutableListOf(), null, null)
            val before = assertNotNull(scene.textMeasurementEnvironment(null))
            canvas.transformed(Affine.translation(7.0, 4.0)) {
                assertEquals(before, scene.textMeasurementEnvironment(null))
            }
            canvas.transformed(Affine.scale(1.125, 1.25)) {
                val scaled = assertNotNull(scene.textMeasurementEnvironment(null))
                assertNotEquals(before, scaled)
                assertEquals(scaled, scene.textMeasurementEnvironment(null))
            }
        }.close()
    }
}

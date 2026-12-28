package io.github.hshevin.marki.drawing

import io.github.hshevin.marki.*
import kotlin.test.*

class JoinedStrokeTest {
    private val ink = Rgba(255, 255, 255)
    private fun corner(elevated: Boolean) = VectorPath {
        moveTo(Pt(3.0, 18.0))
        lineTo(Pt(3.0, 6.0))
        if (elevated) cubicTo(Pt(3.0, 14.0 / 3.0), Pt(11.0 / 3.0, 4.0), Pt(5.0, 4.0))
        else quadTo(Pt(3.0, 4.0), Pt(5.0, 4.0))
        lineTo(Pt(20.0, 4.0))
    }

    private val outline = VectorPath {
        moveTo(Pt(6.0, 3.0))
        lineTo(Pt(18.0, 3.0))
        quadTo(Pt(21.0, 3.0), Pt(21.0, 6.0))
        lineTo(Pt(21.0, 18.0))
        quadTo(Pt(21.0, 21.0), Pt(18.0, 21.0))
        lineTo(Pt(6.0, 21.0))
        quadTo(Pt(3.0, 21.0), Pt(3.0, 18.0))
        lineTo(Pt(3.0, 6.0))
        quadTo(Pt(3.0, 3.0), Pt(6.0, 3.0))
        close()
    }

    @Test fun aTangentJoinCannotProjectAStrokePastTheEndsOfThePath() {
        for (density in listOf(1.0, 1.25, 2.0)) {
            val side = (96 * density).toInt()
            val images = listOf(corner(false), corner(true), outline)
            for (shrink in listOf(1.0, 5.0 / 6.0)) {
                offscreen(side * images.size, side, density) { canvas ->
                    images.forEachIndexed { i, path ->
                        val transform = Affine.translation(i * 96.0 + 48, 48.0) *
                            Affine.scale(shrink) * Affine.translation(-12.0, -12.0)
                        canvas.transformed(transform) { canvas.stroke(path, ink, 1.7) }
                    }
                }.use { image ->
                    for (i in images.indices) {
                        var pixels = 0
                        for (y in 0 until side) for (x in 0 until side) {
                            if (image.pixel(i * side + x, y).a < 10) continue
                            val px = (x + .5) / density
                            val py = (y + .5) / density
                            assertTrue(px in 35.0..61.0 && py in 35.0..61.0,
                                "path $i at scale $density, transform $shrink bled at ($x, $y)")
                            pixels++
                        }
                        assertTrue(pixels >= 12, "empty stroke at $density x $shrink")
                        assertEquals(0, image.pixel(i * side + side / 2, side / 2).a)
                    }
                }
            }
        }
    }
}

package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.test.*

class ThemeTest {
    @Test fun ratiosUseLinearChannelsAndForegroundOpacity() {
        val white = Rgba(255, 255, 255)
        val black = Rgba(0, 0, 0)
        assertEquals(21.0, contrastRatio(white, black), 0.001)
        assertEquals(1.0, contrastRatio(black.withAlpha(0), white))
        assertEquals(4.48, contrastRatio(Rgba(119, 119, 119), white), 0.01)
    }

    @Test fun presetsKeepTextLegibleAndPreserveIntent() {
        for (scheme in listOf(Scheme.light, Scheme.dark)) {
            for (fill in listOf(scheme.surface, scheme.background, scheme.selected)) {
                assertTrue(contrastRatio(scheme.text, fill) >= 4.5)
            }
            assertTrue(contrastRatio(scheme.muted, scheme.surface) >= 4.5)
            for (style in ButtonStyle.entries) {
                for (state in listOf(ControlState(), ControlState(hovered = true), ControlState(pressed = true),
                    ControlState(selected = true), ControlState(focused = true))) {
                    val paint = scheme.button(style, state)
                    assertTrue(contrastRatio(paint.ink, paint.fill ?: scheme.surface) >= 4.5)
                    assertEquals(state.focused, paint.focus != null)
                    paint.focus?.let { assertTrue(contrastRatio(it, paint.fill ?: scheme.surface) >= 3.0) }
                }
                val disabled = scheme.button(style, ControlState(enabled = false))
                assertEquals(disabled, scheme.button(style, ControlState(false, true, true, true, true)))
                assertEquals(scheme.disabled, disabled.ink)
            }
        }
    }

    @Test fun applicationsAndLocalPresetsAreIndependent() {
        val yellow = Rgba(255, 210, 33)
        val blue = DesignSystem()
        val gold = DesignSystem { Theme(it).branded(yellow).withDensity(Density.COMPACT) }
        val small = blue.options("small", "Small", width = 280, height = 180)
        assertEquals(280, small.minWidth)
        assertEquals(180, small.minHeight)
        assertSame(small.colors(true), blue.theme(true).palette.colors())
        assertSame(blue.theme(false), blue.theme(false))
        assertNotSame(small.colors(true), small.colors(false))
        assertNotEquals(yellow, blue.theme(false).palette.accent)
        assertEquals(yellow, gold.options("test", "Test").colors(true).strong)
        assertTrue(gold.theme(false).sizes.control < blue.theme(false).sizes.control)
        val scheme = gold.theme(false).palette
        assertTrue(contrastRatio(scheme.accent, scheme.onAccent) >= 4.5)
        assertTrue(contrastRatio(scheme.focus, scheme.surface) >= 3.0)
        val local = gold.theme(true).withDensity(Density.COMFORTABLE)
        assertEquals(yellow, local.palette.accent)
        assertEquals(Scheme.dark.surface, local.palette.surface)
        assertEquals(blue.theme(true).sizes, local.sizes)
    }

    @Test fun invalidMetricsFailAtTheBoundary() {
        assertFailsWith<IllegalArgumentException> { TextStyle(18.0, 8.0) }
        assertFailsWith<IllegalArgumentException> { Sizes(minField = Double.NaN) }
        assertFailsWith<IllegalArgumentException> { Motion(toggleMs = -1) }
        assertFailsWith<IllegalArgumentException> { IconStyle(stroke = 0.0) }
        assertFailsWith<IllegalArgumentException> { Shape(corner = -1.0) }
    }
}

package io.github.hshevin.marki

import kotlin.test.*

class DesktopCoordinatesTest {
    @Test fun crossingMixedDpiDisplaysUsesLocalScalesAndUnscaledDesktopOrigins() {
        val source = DesktopFrame(Rect(-2400.0, -600.0, 700.0, 500.0), 2.0)
        val target = DesktopFrame(Rect(150.0, -450.0, 920.0, 650.0), 1.25)
        val desktop = source.toDesktop(Pt(1400.0, 300.0))
        assertEquals(Pt(400.0, 0.0), desktop)
        assertFalse(source.contains(desktop))
        assertTrue(target.contains(desktop))
        assertEquals(Pt(200.0, 360.0), target.toLocal(desktop))
        assertEquals(desktop, target.toDesktop(target.toLocal(desktop)))
        assertFalse(target.copy(visible = false).contains(desktop))
        assertFailsWith<IllegalArgumentException> { source.copy(unitsPerPoint = Double.NaN) }
    }

    @Test fun aRemovedMonitorAndAChangedWorkAreaPreserveLogicalSizeWhenItFits() {
        val now = DesktopScreen(Rect(-1920.0, -120.0, 1920.0, 1080.0), 1.5)
        assertEquals(Rect(-600.0, -120.0, 400.0, 200.0), now.fit(Rect(6000.0, -2700.0, 400.0, 200.0)))
        assertEquals(Rect(-1920.0, -120.0, 1280.0, 720.0), now.fit(Rect(2200.0, 500.0, 1920.0, 1080.0)))
    }
}

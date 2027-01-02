@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)
@file:Suppress("DEPRECATION")

package io.github.hshevin.marki

import io.github.hshevin.marki.design.ListViewport

import kotlinx.cinterop.*
import platform.AppKit.*
import platform.Foundation.*
import platform.darwin.NSObject
import kotlin.test.*

class MacAccessTest {
    private val bounds = Rect(0.0, 0.0, 500.0, 320.0)
    private fun MacWindow.frame(scale: Double = 1.0) = owner.paint(TestCanvas(), bounds, scale, false)
    private fun window(draw: (Window, Scene) -> Unit, test: MacWindow.() -> Unit) {
        NSApplication.sharedApplication.setActivationPolicy(NSApplicationActivationPolicy.NSApplicationActivationPolicyAccessory)
        val host = MacWindow(options) { owner ->
            object : WindowContent {
                override fun paint(scene: Scene, bounds: Rect) = draw(owner, scene)
            }
        }
        host.native.apply {
            alphaValue = 0.0
            ignoresMouseEvents = true
            animationBehavior = NSWindowAnimationBehaviorNone
            tabbingMode = NSWindowTabbingMode.NSWindowTabbingModeDisallowed
            orderFront(null)
            makeFirstResponder(host.surface)
        }
        try {
            host.frame()
            // The first request schedules the next paint. It must not re-enter the drawing code.
            (host.surface as NSObject).accessibilityAttributeValue(NSAccessibilityChildrenAttribute)
            host.frame()
            host.test()
        } finally { host.native.close() }
    }

    private fun NSAccessibilityProtocol.child(id: String) =
        accessibilityChildren().orEmpty().filterIsInstance<NSAccessibilityProtocol>()
            .single { it.accessibilityIdentifier() == id }

    @Test fun appKitEnumeratesClippedControlsAndRejectsOldReferences() {
        var subject = "one"
        val presses = mutableListOf<String>()
        lateinit var last: NSAccessibilityElement
        window({ _, scene ->
            scene.inside(Rect(12.0, 18.0, 100.0, 50.0)) {
                scene.item("go", Rect(-20.0, 5.0, 90.0, 30.0), "Go", role = Role.BUTTON, subject = subject, hint = "Return") {
                    presses += subject
                }
            }
            scene.item("stop", Rect(0.0, 100.0, 50.0, 24.0), "Stop", role = Role.BUTTON, enabled = false) { fail("Disabled") }
        }) {
            assertTrue(native.accessibilityChildren().orEmpty().contains(surface))
            val child = surface.child("go") as NSAccessibilityElement
            assertEquals(NSAccessibilityButtonRole, child.accessibilityRole())
            assertEquals("Go", child.accessibilityLabel())
            assertEquals("Return", child.accessibilityHelp())
            assertTrue(child.accessibilityNotifiesWhenDestroyed())
            assertEquals(surface, child.accessibilityParent())
            assertEquals(native, child.accessibilityWindow())
            assertSame(child, ((surface as NSObject).accessibilityAttributeValue(NSAccessibilityChildrenAttribute) as List<*>).first())
            assertEquals(2uL, surface.accessibilityArrayAttributeCount(NSAccessibilityChildrenAttribute))
            assertEquals(NSAccessibilityButtonRole, child.accessibilityAttributeValue(NSAccessibilityRoleAttribute))
            assertEquals("Go", child.accessibilityAttributeValue(NSAccessibilityDescriptionAttribute))
            for (key in child.accessibilityAttributeNames().filterIsInstance<String>()) {
                assertNotNull(child.accessibilityAttributeValue(key), key)
            }
            assertTrue(child.accessibilityActionNames().contains(NSAccessibilityPressAction))
            for (density in listOf(1.0, 2.0)) {
                native.setFrameOrigin(NSMakePoint(40.0 * density, 15.0 * density))
                frame(density)
                assertSame(child, surface.child("go"))
                val at = native.convertRectToScreen(surface.convertRect(NSMakeRect(12.0, 23.0, 70.0, 30.0), toView = null))
                assertTrue(NSEqualRects(at, child.accessibilityFrame()))
                assertEquals(child, surface.accessibilityHitTest(at.useContents { NSMakePoint(origin.x + 5, origin.y + 5) }))
            }
            val stopped = surface.child("stop") as NSAccessibilityElement
            assertFalse(stopped.isAccessibilityEnabled())
            assertFalse(stopped.accessibilityPerformPress())
            assertFalse(stopped.accessibilityActionNames().contains(NSAccessibilityPressAction))
            child.setAccessibilityFocused(true)
            frame()
            assertTrue(child.isAccessibilityFocused())
            assertEquals(child, surface.accessibilityFocusedUIElement())
            child.accessibilityPerformAction(NSAccessibilityPressAction)
            assertEquals(listOf("one"), presses)
            subject = "two"
            frame()
            assertFalse(child.isAccessibilityElement())
            assertFalse(child.accessibilityPerformPress())
            assertNull(child.accessibilityParent())
            last = surface.child("go") as NSAccessibilityElement
            assertTrue(last.accessibilityPerformPress())
        }
        assertFalse(last.accessibilityPerformPress())
        assertTrue(last.accessibilityActionNames().isEmpty())
        assertEquals(listOf("one", "two"), presses)
    }

    @Test fun nativeAndLegacyRangeQueriesRespectTheVisibleOrientation() {
        val columns = CursorDivider("split")
        var width = 90.0
        val scroll = ScrollState().apply { layout(800.0, 100.0) }
        window({ win, scene ->
            columns.draw(scene, bounds, width, 50.0, bounds.w - 100.0) {
                width = it
                win.invalidate()
            }
            scroll.bar(scene, "code", "Code", Rect(10.0, 208.0, 100.0, 9.0), Axis.HORIZONTAL, win::invalidate)
        }) {
            val splitter = surface.child("split/divider") as NSAccessibilityElement
            assertEquals(NSAccessibilitySplitterRole, splitter.accessibilityRole())
            assertEquals(NSAccessibilityOrientationVertical, splitter.accessibilityOrientation())
            assertEquals(NSAccessibilityVerticalOrientationValue, splitter.accessibilityAttributeValue(NSAccessibilityOrientationAttribute))
            splitter.setAccessibilityValue(NSNumber(double = (120.0 - 4) / (bounds.w - 8)))
            frame()
            assertEquals(120.0, width, 1e-8)
            val bar = surface.child("code") as NSAccessibilityElement
            assertEquals(NSAccessibilityOrientationHorizontal, bar.accessibilityOrientation())
            assertEquals(NSAccessibilityHorizontalOrientationValue, bar.accessibilityAttributeValue(NSAccessibilityOrientationAttribute))
            assertTrue(bar.accessibilityPerformIncrement())
            frame()
            assertEquals(36.0, scroll.offset)
        }
    }

    @Test fun listSelectionRevealAndRangeUseTheLiveControls() {
        var selected = 1
        val list = ListViewport()
        window({ win, scene ->
            list.layout(scene, "list", "Notes", Rect(0.0, 0.0, 175.0, 60.0), 100, 30.0, selected,
                { i -> ListRow("row-$i", "Row $i") { selected = i; win.invalidate() } }, win::invalidate) { _, _, _ -> }
        }) {
            val root = surface.child("list")
            assertEquals(NSAccessibilityListRole, root.accessibilityRole())
            assertEquals(100L, root.accessibilityRowCount())
            val first = root.child("row-0")
            assertEquals(root, first.accessibilityParent())
            assertEquals(0L, first.accessibilityIndex())
            assertEquals(listOf(root.child("row-1")), root.accessibilitySelectedChildren())
            root.setAccessibilitySelectedChildren(listOf(first))
            assertEquals(0, selected)
            frame()
            val neighbor = root.child("row-2")
            assertFalse(root.accessibilityVisibleChildren().orEmpty().contains(neighbor))
            neighbor.setAccessibilityFocused(true)
            frame()
            assertTrue(root.accessibilityVisibleChildren().orEmpty().contains(neighbor))
            val bar = root.child("list-scroll") as NSAccessibilityElement
            assertEquals(NSAccessibilityScrollBarRole, bar.accessibilityRole())
            assertEquals(0.0, (bar.accessibilityMinValue() as NSNumber).doubleValue)
            assertEquals(2940.0, (bar.accessibilityMaxValue() as NSNumber).doubleValue)
            assertTrue(bar.accessibilityPerformIncrement())
            frame()
            assertTrue(bar.accessibilityPerformDecrement())
            frame()
            bar.accessibilitySetValue(NSNumber(double = 450.0), NSAccessibilityValueAttribute)
            frame()
            assertEquals(450.0, list.scroll.offset)
            assertEquals(450.0, (bar.accessibilityValue() as NSNumber).doubleValue)
        }
    }

    @Test fun progressIsReadOnlyAndCanLoseItsNumericValue() {
        var maximum = 1.0
        window({ _, scene ->
            scene.describe(ControlInfo("progress", bounds, "Transfer", Role.STATUS, readOnly = true,
                range = ControlRange(0.0, maximum, maximum / 2, 0.0, Axis.HORIZONTAL)))
        }) {
            val bar = surface.child("progress") as NSAccessibilityElement
            assertEquals(NSAccessibilityProgressIndicatorRole, bar.accessibilityRole())
            assertEquals(0.0, (bar.accessibilityMinValue() as NSNumber).doubleValue)
            assertEquals(1.0, (bar.accessibilityMaxValue() as NSNumber).doubleValue)
            assertFalse(bar.accessibilityIsAttributeSettable(NSAccessibilityValueAttribute))
            assertFalse(bar.accessibilityPerformIncrement())
            bar.setAccessibilityValue(NSNumber(double = .8))
            assertEquals(.5, (bar.accessibilityValue() as NSNumber).doubleValue)
            maximum = 0.0
            frame()
            assertEquals(NSAccessibilityProgressIndicatorRole, bar.accessibilityRole())
            assertNull(bar.accessibilityValue())
            assertNull(bar.accessibilityMinValue())
            assertNull(bar.accessibilityMaxValue())
        }
    }

    @Test fun adjustableHandleExposesASliderWithRangeAndExactActions() {
        var quality = 30.0
        window({ _, scene ->
            scene.rangeInput("quality", "Quality", Rect(8.0, 10.0, 188.0, 42.0), RangeInput(
                ControlRange(0.0, 100.0, quality, 5.0, Axis.HORIZONTAL), { p, _ -> p.x }, { quality = it },
            ))
        }) {
            val track = surface.child("quality") as NSAccessibilityElement
            assertEquals(NSAccessibilitySliderRole, track.accessibilityRole())
            assertEquals(0.0, (track.accessibilityMinValue() as NSNumber).doubleValue)
            assertEquals(100.0, (track.accessibilityMaxValue() as NSNumber).doubleValue)
            assertTrue(track.accessibilityPerformIncrement())
            frame()
            assertEquals(35.0, quality)
            track.setAccessibilityValue(NSNumber(double = 62.5))
            frame()
            assertEquals(62.5, (track.accessibilityValue() as NSNumber).doubleValue)
            assertTrue(track.accessibilityPerformDecrement())
            assertEquals(57.5, quality)
        }
    }

    @Test fun nativeEditingReplacesOneFieldAndCompositionBlocksOtherActions() {
        val read = TextField("read", "Read only", "Original", readOnly = true)
        val field = TextField("editable", "Title")
        var pressed = false
        window({ win, scene ->
            win.field(scene, read, Rect(4.0, 4.0, 200.0, 28.0))
            win.field(scene, field, Rect(4.0, 40.0, 200.0, 28.0))
            scene.item("press", Rect(4.0, 78.0, 100.0, 24.0), "Press", role = Role.BUTTON) { pressed = true }
        }) {
            val locked = surface.child("read") as NSAccessibilityElement
            assertFalse(locked.accessibilityIsAttributeSettable(NSAccessibilityValueAttribute))
            locked.setAccessibilityValue("Rejected")
            assertEquals("Original", read.text)
            assertTrue(locked.accessibilityPerformPress())
            frame()
            val original = assertNotNull(editor)
            assertFalse(original.editable)
            assertTrue(original.selectable)
            assertSame(original, surface.child("read"))
            assertFalse(original.accessibilityIsAttributeSettable(NSAccessibilityValueAttribute))
            original.setAccessibilityValue("Rejected")
            assertEquals("Original", original.string)
            owner.finishText()
            frame()
            val title = surface.child("editable")
            title.setAccessibilityValue("Prefix")
            assertEquals("Prefix", field.text)
            title.setAccessibilityFocused(true)
            frame()
            val input = assertNotNull(editor)
            assertSame(input, surface.child("editable"))
            assertEquals(surface, input.accessibilityParent())
            assertSame(input, surface.accessibilityFocusedUIElement())
            assertEquals(3, surface.accessibilityChildren().size)
            assertFalse(title.isAccessibilityElement())
            input.setMarkedText("pin", NSMakeRange(3u, 0u), NSMakeRange(NSNotFound.toULong(), 0u))
            input.didChangeText()
            assertTrue(input.hasMarkedText())
            assertFalse(surface.child("press").accessibilityPerformPress())
            assertFalse(pressed)
            assertEquals("Prefix", field.text)
            input.insertText("拼", NSMakeRange(NSNotFound.toULong(), 0u))
            input.didChangeText()
            assertEquals("Prefix拼", field.text)
        }
    }

    @Test fun aLongNativeTitleDoesNotObscureAdjacentButtonsInScreenHitTests() {
        val title = TextField("title", "Title", "x".repeat(120))
        val adjacent = Rect(6.0, 16.0, 66.0, 30.0)
        window({ win, scene ->
            scene.item("save", adjacent, "Save", role = Role.BUTTON) {}
            win.field(scene, title, Rect(86.0, 16.0, 140.0, 30.0))
        }) {
            owner.focus(title)
            frame()
            native.displayIfNeeded()
            val point = NSMakePoint(adjacent.centerX, adjacent.centerY)
            val screen = native.convertPointToScreen(surface.convertPoint(point, toView = null))
            assertEquals(surface.child("save"), surface.accessibilityHitTest(screen))
        }
    }

    @Test fun secureFieldCommandsTransferFocusAndKeepTheLastEdit() {
        var submits = 0
        val password = TextField("secret", "Password", "key", password = true, onSubmit = { submits++ })
        val note = TextField("note", "Note")
        window({ win, scene ->
            win.field(scene, password, Rect(10.0, 8.0, 160.0, 28.0))
            win.field(scene, note, Rect(10.0, 45.0, 160.0, 28.0))
        }) {
            if (!native.keyWindow) native.becomeKeyWindow()
            fun send(text: String, code: Int) {
                val event = checkNotNull(NSEvent.keyEventWithType(NSEventTypeKeyDown, NSMakePoint(0.0, 0.0), 0u,
                    NSProcessInfo.processInfo.systemUptime, native.windowNumber, null, text, text, false, code.toUShort()))
                native.sendEvent(event)
            }
            owner.focus(password)
            send("a", 0)
            send("\t", 48)
            assertEquals("keya", password.text)
            assertSame(note, owner.surface.focused)
            assertEquals(editor, native.firstResponder)
            send("\t", 48)
            assertSame(password, owner.surface.focused)
            send("\r", 36)
            assertEquals(1, submits)
            assertNull(owner.surface.focused)
            assertEquals(surface, native.firstResponder)
            assertEquals("keya", password.text)
        }
    }

    @Test fun secureEditorNeverRevealsItsValueAndSurvivesCovering() {
        val field = TextField("password", "Password", "private", password = true)
        window({ win, scene -> win.field(scene, field, Rect(10.0, 14.0, 160.0, 28.0)) }) {
            val proxy = surface.child("password")
            assertTrue(proxy.isAccessibilityProtectedContent())
            assertNull(proxy.accessibilityValue())
            assertEquals(NSAccessibilitySecureTextFieldSubrole, proxy.accessibilitySubrole())
            assertTrue(proxy.accessibilityPerformPress())
            frame()
            val fieldView = surface.subviews.filterIsInstance<NSSecureTextField>().single()
            val cell = surface.child("password")
            assertEquals<Any?>(fieldView.cell, cell)
            assertEquals("Password", cell.accessibilityLabel())
            assertEquals(NSAccessibilitySecureTextFieldSubrole, cell.accessibilitySubrole())
            assertNotEquals(field.text, cell.accessibilityValue())
            val input = assertNotNull(editor)
            input.insertText("!", NSMakeRange(NSNotFound.toULong(), 0u))
            input.didChangeText()
            assertEquals("private!", field.text)
            owner.surface.cover(bounds)
            assertTrue(surface.accessibilityChildren().isEmpty())
            assertTrue(fieldView.hidden)
            owner.surface.cover(null)
            frame()
            assertEquals(cell, surface.child("password"))
            assertNotEquals(field.text, cell.accessibilityValue())
            owner.finishText()
            assertEquals("", fieldView.stringValue)
            assertEquals("private!", field.text)
        }
    }
}

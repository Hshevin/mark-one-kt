@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)
@file:Suppress("DEPRECATION")

package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlinx.cinterop.*
import platform.AppKit.*
import platform.CoreGraphics.*
import platform.Foundation.*
import platform.darwin.NSObject
import kotlin.test.*

class MacDesignAccessTest {
    @Test fun replacingTheSubjectRemovesTheActualInnerRingInTheFirstAppKitFrame() {
        NSApplication.sharedApplication.setActivationPolicy(NSApplicationActivationPolicy.NSApplicationActivationPolicyAccessory)
        val theme = Theme(false, palette = Scheme.light.copy(focus = Rgba(233, 21, 122)))
        val design = DesignSystem { theme }
        var target = "before"
        var declarations = 0
        val host = MacWindow(design.options("test.focus", "Focus", 420, 240)) { window ->
            design.content(window) {
                declarations++
                button("edit", "Edit", subject = target) { fail("Retired action") }
            }
        }
        val view = host.surface
        fun drawAndSampleInnerStroke(): UInt {
            val space = assertNotNull(CGColorSpaceCreateWithName(kCGColorSpaceSRGB))
            val context = try {
                assertNotNull(CGBitmapContextCreate(null, 420u, 240u, 8u, 0u, space,
                    CGImageAlphaInfo.kCGImageAlphaPremultipliedLast.value))
            } finally { CGColorSpaceRelease(space) }
            try {
                // A view cache may repaint while servicing accessibility requests. Drive exactly one frame.
                val before = declarations
                CGContextTranslateCTM(context, 0.0, 240.0)
                CGContextScaleCTM(context, 1.0, -1.0)
                NSGraphicsContext.saveGraphicsState()
                try {
                    NSGraphicsContext.setCurrentContext(NSGraphicsContext.graphicsContextWithCGContext(context, flipped = true))
                    host.owner.paint(macCanvas(context), Rect(0.0, 0.0, 420.0, 240.0), 1.0, false)
                } finally { NSGraphicsContext.restoreGraphicsState() }
                assertEquals(before + 1, declarations)
                // Inside the design stroke, clear of corners and the ordinary 1pt framework ring.
                val x = (1.5 * theme.shape.focus).toInt()
                val y = (theme.sizes.control / 2).toInt()
                val pixels = assertNotNull(CGBitmapContextGetData(context)).reinterpret<UIntVar>()
                return pixels[y * (CGBitmapContextGetBytesPerRow(context).toInt() / 4) + x]
            } finally { CGContextRelease(context) }
        }
        fun edit() = view.accessibilityChildren().orEmpty().filterIsInstance<NSAccessibilityProtocol>()
            .single { it.accessibilityIdentifier() == "edit" }
        try {
            host.native.apply {
                alphaValue = 0.0
                ignoresMouseEvents = true
                animationBehavior = NSWindowAnimationBehaviorNone
                tabbingMode = NSWindowTabbingMode.NSWindowTabbingModeDisallowed
                orderFront(null)
            }
            host.owner.surface.enableSemantics()
            val idle = drawAndSampleInnerStroke()
            val old = edit()
            old.setAccessibilityFocused(true)
            assertEquals("edit", host.owner.surface.focusedControlId)
            assertNotEquals(idle, drawAndSampleInnerStroke(), "The first focused frame must contain the design stroke")
            assertTrue(old.isAccessibilityFocused())
            target = "after"
            host.owner.invalidate()
            assertEquals(idle, drawAndSampleInnerStroke(), "The replacement must not inherit the design stroke")
            assertFalse(old.accessibilityPerformPress())
            assertFalse(edit().isAccessibilityFocused())
        } finally { host.native.close() }
    }

    @Test fun nativeChildrenFollowTheSameReflowThemeAndToggleAsTheWindow() {
        NSApplication.sharedApplication.setActivationPolicy(NSApplicationActivationPolicy.NSApplicationActivationPolicyAccessory)
        val design = DesignSystem()
        val field = TextField("query", "搜索")
        var checked = false
        val host = MacWindow(design.options("test.design", "Design", 680, 420)) { window ->
            design.content(window) {
                toolbar {
                    iconButton("back", Icon.BACK, "返回") {}
                    title("title", "文件列表")
                    spacer()
                    searchField(field)
                    button("refresh", "刷新") {}
                }
                settingsPanel("options", "设置") {
                    switch("toggle", "自动保存", checked) { checked = it }
                }
            }
        }
        val view = host.surface
        fun frame() {
            val image = assertNotNull(view.bitmapImageRepForCachingDisplayInRect(view.bounds))
            view.cacheDisplayInRect(view.bounds, image)
        }
        fun child(id: String) = view.accessibilityChildren().orEmpty().filterIsInstance<NSAccessibilityProtocol>()
            .single { it.accessibilityIdentifier() == id }
        try {
            host.native.apply {
                alphaValue = 0.0
                ignoresMouseEvents = true
                animationBehavior = NSWindowAnimationBehaviorNone
                tabbingMode = NSWindowTabbingMode.NSWindowTabbingModeDisallowed
                orderFront(null)
            }
            frame()
            (view as NSObject).accessibilityAttributeValue(NSAccessibilityChildrenAttribute)
            frame()
            val back = child("back")
            assertEquals("返回", back.accessibilityLabel())
            val toggle = child("toggle")
            assertEquals(NSAccessibilityCheckBoxRole, toggle.accessibilityRole())
            assertFalse((toggle.accessibilityValue() as NSNumber).boolValue)
            assertTrue(toggle.accessibilityPerformPress())
            frame()
            assertTrue(checked)
            assertTrue((toggle.accessibilityValue() as NSNumber).boolValue)
            val search = child("query")
            assertEquals(NSAccessibilityTextFieldRole, search.accessibilityRole())
            search.setAccessibilityFocused(true)
            frame()
            val editor = assertNotNull(host.editor)
            host.owner.appearance = Appearance.DARK
            host.native.setContentSize(NSMakeSize(320.0, 420.0))
            frame()
            assertSame(editor, host.editor)
            assertSame(back, child("back"))
            val refresh = child("refresh")
            val at = refresh.accessibilityFrame()
            assertTrue(at.useContents { size.width > 0 && size.height > 0 })
            assertEquals(refresh, view.accessibilityHitTest(at.useContents { NSMakePoint(origin.x + 3, origin.y + 3) }))
        } finally { host.native.close() }
    }
}

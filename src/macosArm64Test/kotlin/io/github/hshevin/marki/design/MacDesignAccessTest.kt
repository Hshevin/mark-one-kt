@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)
@file:Suppress("DEPRECATION")

package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlinx.cinterop.*
import platform.AppKit.*
import platform.Foundation.*
import platform.darwin.NSObject
import kotlin.test.*

class MacDesignAccessTest {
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

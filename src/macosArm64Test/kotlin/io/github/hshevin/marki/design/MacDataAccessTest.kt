@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)
@file:Suppress("DEPRECATION")

package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlinx.cinterop.*
import platform.AppKit.*
import platform.Foundation.*
import platform.darwin.NSObject
import kotlin.test.*

class MacDataAccessTest {
    private data class Row(val key: String, val name: String, val parent: String? = null)

    private fun NSAccessibilityProtocol.child(id: String) =
        accessibilityChildren().orEmpty().filterIsInstance<NSAccessibilityProtocol>()
            .single { it.accessibilityIdentifier() == id }

    @Test fun appKitCanSortSelectRevealEditAndExpandInClippedViews() {
        NSApplication.sharedApplication.setActivationPolicy(NSApplicationActivationPolicy.NSApplicationActivationPolicyAccessory)
        val design = DesignSystem()
        val columns = listOf(
            DataColumn<Row>("name", "Title", comparator = compareBy { it.name },
                edit = { row, text -> row.copy(name = text) }) { it.name },
            DataColumn<Row>("id", "Key", width = 260.0) { it.key },
        )
        val rows = listOf(Row("a", "Two"), Row("b", "One")) + List(100) { Row("i$it", "Z$it") }
        val files = DataModel(rows, columns, Row::key)
        val folders = DataModel(listOf(Row("n", "Folder"), Row("m", "File", "n")), columns, Row::key, Row::parent)
        val host = MacWindow(design.options("test.data", "Data", 360, 420)) { window ->
            design.content(window) {
                table("files", "Files", files, Size(height = 172.0))
                tree("folders", "Folders", folders, Size(height = 172.0))
            }
        }
        val view = host.surface
        fun frame() {
            val image = assertNotNull(view.bitmapImageRepForCachingDisplayInRect(view.bounds))
            view.cacheDisplayInRect(view.bounds, image)
        }
        try {
            host.native.apply {
                alphaValue = 0.0
                ignoresMouseEvents = true
                animationBehavior = NSWindowAnimationBehaviorNone
                tabbingMode = NSWindowTabbingMode.NSWindowTabbingModeDisallowed
                orderFront(null)
                makeFirstResponder(view)
            }
            frame()
            (view as NSObject).accessibilityAttributeValue(NSAccessibilityChildrenAttribute)
            frame()
            val table = view.child("files")
            assertEquals(NSAccessibilityListRole, table.accessibilityRole())
            assertEquals(102L, table.accessibilityRowCount())
            val first = table.child("files.row.a")
            assertEquals(NSAccessibilityRowRole, first.accessibilityRole())
            table.setAccessibilitySelectedChildren(listOf(first))
            frame()
            assertEquals(listOf(first), table.accessibilitySelectedChildren())
            val header = table.child("files.header.name")
            assertTrue(header.accessibilityPerformPress())
            frame()
            assertEquals("a", files.selectedKey)
            assertEquals(1L, first.accessibilityIndex())
            assertSame(first, table.child("files.row.a"))
            val cell = first.child("files.row.a.cell.name")
            assertEquals("Title，Two，可编辑", cell.accessibilityLabel())
            val center = cell.accessibilityFrame().useContents {
                NSMakePoint(origin.x + size.width / 2, origin.y + size.height / 2)
            }
            assertEquals(cell, view.accessibilityHitTest(center))
            assertTrue(cell.accessibilityPerformPress())
            frame()
            val edit = assertNotNull(host.editor)
            assertSame(edit, view.child("files.row.a.cell.name.editor"))
            assertEquals("Title，Two", edit.accessibilityLabel())
            assertEquals("Two", edit.string)
            assertEquals(3uL, edit.selectedRange.useContents { length })
            edit.setMarkedText("pin", NSMakeRange(3u, 0u), NSMakeRange(NSNotFound.toULong(), 0u))
            edit.didChangeText()
            assertTrue(edit.hasMarkedText())
            assertFalse(header.accessibilityPerformPress())
            edit.insertText("拼", NSMakeRange(NSNotFound.toULong(), 0u))
            edit.didChangeText()
            assertEquals("Two", files.row("a")!!.name)
            host.owner.appearance = Appearance.DARK
            host.native.setContentSize(NSMakeSize(340.0, 420.0))
            frame()
            assertSame(edit, host.editor)
            assertTrue(host.owner.surface.key(Key("enter")))
            frame()
            assertNull(host.editor)
            assertEquals("拼", files.row("a")!!.name)
            assertFalse(cell.accessibilityPerformPress())
            val neighbor = table.accessibilityChildren().orEmpty().filterIsInstance<NSAccessibilityProtocol>()
                .first { it.accessibilityRole() == NSAccessibilityRowRole && it !in table.accessibilityVisibleChildren().orEmpty() }
            neighbor.setAccessibilityFocused(true)
            frame()
            assertTrue(neighbor in table.accessibilityVisibleChildren().orEmpty())
            val tree = view.child("folders")
            val disclosure = tree.child("folders.row.n").child("folders.row.n.toggle")
            assertEquals("展开 Folder", disclosure.accessibilityLabel())
            assertTrue(disclosure.accessibilityPerformPress())
            frame()
            assertEquals(2L, tree.accessibilityRowCount())
            assertEquals("收起 Folder", disclosure.accessibilityLabel())
            val file = tree.child("folders.row.m")
            assertEquals("File，第 2 级", file.accessibilityLabel())
            assertTrue(disclosure.accessibilityPerformPress())
            frame()
            assertFalse(file.accessibilityPerformPress())
            assertEquals(1L, tree.accessibilityRowCount())
        } finally { host.native.close() }
    }
}

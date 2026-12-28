@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlinx.cinterop.*
import kotlin.test.*
import platform.windows.*

class WinDataAccessTest {
    private data class Row(val id: String, val title: String, val parent: String? = null)

    @Test fun automationProvidersReachSortedRowsNativeEditAndDisclosureChildren() {
        val hwnd = assertNotNull(CreateWindowExW(0u, "STATIC", "", WS_POPUP.toUInt(),
            0, 0, 900, 700, null, null, GetModuleHandleW(null), null))
        lateinit var ui: UiState
        val host = WinView(hwnd, object : SurfaceContent {
            override fun key(event: Key) = ui.key(event)
        }) {}
        val ref = StableRef.create(host)
        ui = UiState(host.surface)
        try {
            assertNotEquals(0, SetWindowSubclass(hwnd, staticCFunction { window, message, w, l, _, data ->
                val view = data.toLong().toCPointer<CPointed>()!!.asStableRef<WinView>().get()
                view.message(message.toInt(), w, l) ?: DefSubclassProc(window, message, w, l)
            }, 1u, ref.asCPointer().toLong().toULong()))
            val columns = listOf(DataColumn<Row>("title", "Title", comparator = compareBy { it.title },
                edit = { item, text -> item.copy(title = text) }) { it.title })
            val data = DataModel(listOf(Row("b", "Beta"), Row("a", "Alpha")), columns, Row::id)
            val nodes = DataModel(listOf(Row("p", "Parent"), Row("c", "Child", "p")),
                columns, Row::id, Row::parent)
            data.select("b")
            val box = Rect(0.0, 0.0, 440.0, 320.0)
            val theme = Theme(false)
            fun frame() {
                host.paint(LayoutCanvas, box, 1.5, null) {
                    host.surface.frame(1.5) { targets, hover, down ->
                        val scene = Scene(LayoutCanvas, theme.palette.colors(), 1.5, targets, hover, down)
                        host.surface.describe(scene, box) {
                            ui.paint(scene, box, theme) {
                                table("grid", "Documents", data, Size(height = 146.0))
                                tree("tree", "Folders", nodes, Size(height = 146.0))
                            }
                        }
                    }
                }
            }
            host.surface.enableSemantics()
            frame()
            automation(hwnd) {
                assertEquals(50008, type(find("Documents")))
                val table = first(fragment(host.access))
                val header = first(table)
                val initial = assertNotNull(next(header))
                val selection = pattern(initial, 10010)
                assertTrue(selected(selection))
                assertEquals(0, invoke(pattern(header, 10000)))
                onWindow {
                    frame()
                    assertEquals("b", data.selectedKey)
                    assertEquals(1, data.selectedIndex)
                }
                assertTrue(selected(selection))
                val input = pattern(first(initial), 10000)
                assertEquals(0, invoke(input))
                onWindow {
                    frame()
                    val editor = assertNotNull(host.editor)
                    assertEquals(editor, FindWindowExW(hwnd, null, "EDIT", null))
                    assertEquals(4L shl 16, SendMessageW(editor, EM_GETSEL.toUInt(), 0uL, 0))
                    SetWindowTextW(editor, "校订")
                    assertEquals("Beta", data.row("b")!!.title)
                    assertTrue(host.surface.key(Key("enter")))
                    frame()
                    assertNull(host.editor)
                    assertEquals("校订", data.row("b")!!.title)
                }
                assertTrue(invoke(input) < 0)
                val tree = assertNotNull(next(table))
                val folder = first(tree)
                val disclosure = pattern(first(folder), 10000)
                assertEquals(0, invoke(disclosure))
                onWindow {
                    frame()
                    assertEquals(2, nodes.count)
                }
                val child = pattern(first(assertNotNull(next(folder))), 10000)
                assertEquals(0, invoke(child))
                onWindow {
                    frame()
                    assertEquals("c", nodes.selectedKey)
                }
                assertEquals(0, invoke(disclosure))
                onWindow {
                    frame()
                    assertEquals(1, nodes.count)
                    assertEquals("p", nodes.selectedKey)
                }
                assertTrue(invoke(child) < 0)
            }
        } finally {
            ui.clear()
            host.surface.close()
            DestroyWindow(hwnd)
            ref.dispose()
        }
    }
}

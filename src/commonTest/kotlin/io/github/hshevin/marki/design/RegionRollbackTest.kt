package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.test.*

class RegionRollbackTest {
    private val page = UiState()
    private val events = mutableListOf<String>()
    private val theme = Theme(false)
    private val hits = mutableListOf<Hit>()

    private fun paint(width: Double = 460.0, content: Ui.() -> Unit) {
        hits.clear()
        val scene = Scene(MeasuredCanvas(), theme.palette.colors(), 1.0, hits, null, null)
        page.paint(scene, Rect(0.0, 0.0, width, 570.0), theme, body = content)
    }

    private fun Ui.tail(abort: Boolean) {
        custom("last", Size(height = 20.0)) { if (abort) error("failed after registration") }
    }

    @Test fun aLateFailureKeepsListAndFormActionsUntilTheNextCompleteFrame() {
        val name = TextField("name", "Name")
        lateinit var withdrawn: Hit
        fun draw(label: String, abort: Boolean = false) = paint {
            region("list", label) {
                list("files", "Files", 1, selected = 0, size = Size(height = 60.0)) {
                    ListRow("one", "One") { events += "row $label" }
                }
            }
            region("form", label) {
                form("save", "Name", onSubmit = { events += "submit $label" }) {
                    field(name)
                }
            }
            custom("last", Size(height = 20.0)) {
                if (abort) {
                    withdrawn = hits.single { it.id == "form/save/submit" }
                    error("failed after registration")
                }
            }
        }
        draw("old")
        val old = hits.single { it.id == "form/save/submit" }
        assertFailsWith<IllegalStateException> { draw("bad", true) }
        assertTrue(hits.isEmpty(), "a failed registration must be removed from the scene")
        withdrawn.run()
        assertTrue(events.isEmpty())
        assertTrue(page.key(Key("space")))
        assertTrue(page.fieldKey(name, Key("enter")))
        draw("new")
        old.run()
        assertTrue(page.key(Key("space")))
        assertTrue(page.fieldKey(name, Key("enter")))
        assertEquals(listOf("row old", "submit old", "row new", "submit new"), events)
    }

    @Test fun reusedDataBindingsRestoreViewportAndActivationAfterFailure() {
        val model = DataModel(List(60) { "key$it" }, listOf(DataColumn<String>("name", "Item") { it }), { it })
        model.select("key3", "name")
        fun draw(label: String, width: Double, abort: Boolean = false) = paint(width) {
            region("parent", label) {
                table("grid", "Items", model, Size(height = 180.0)) { events += "$label $it" }
            }
            tail(abort)
        }
        draw("old", 460.0)
        val binding = (page.input["parent/grid"] as DataBinding<*>)
        val original = binding.viewport.bounds
        assertFailsWith<IllegalStateException> { draw("bad", 160.0, true) }
        assertSame(binding, (page.input["parent/grid"] as DataBinding<*>))
        assertEquals(original, binding.viewport.bounds)
        assertTrue(page.key(Key("enter")))
        draw("new", 160.0)
        assertTrue(page.key(Key("enter")))
        assertEquals(listOf("old key3", "new key3"), events)
    }

    @Test fun failedModalCannotTakeEscapeOrReplaceTheLastDismissHandler() {
        fun draw(label: String, abort: Boolean = false) = paint {
            region("confirm", label) {
                dialog("dialog", true, "Close?", onDismiss = { events += label }) { tail(abort) }
            }
        }
        assertFailsWith<IllegalStateException> { draw("unpublished", true) }
        assertFalse(page.key(Key("escape")))
        draw("original")
        assertFailsWith<IllegalStateException> { draw("bad", true) }
        assertTrue(page.key(Key("escape")))
        draw("replacement")
        assertTrue(page.key(Key("escape")))
        assertEquals(listOf("original", "replacement"), events)
    }

    @Test fun formValidationIsLiveEvenWhenTheEnclosingInputsAreStable() {
        val name = TextField("name", "Name", "Ada")
        fun draw() = paint {
            region("editor", name) {
                form("profile", "Profile", onSubmit = { events += name.text }) {
                    field(name) { if (it.isBlank()) "Required" else null }
                }
            }
        }
        draw()
        assertTrue(hits.any { it.id == "editor/profile/submit" })
        name.update("")
        draw()
        assertFalse(hits.any { it.id == "editor/profile/submit" })
        assertTrue(page.fieldKey(name, Key("enter")))
        assertTrue(events.isEmpty())
    }

    @Test fun failedLayoutDoesNotConsumeAnEndKeyWaitingForANonemptyListViewport() {
        var selected = -1
        val visited = mutableListOf<Int>()
        fun draw(label: String, height: Double, abort: Boolean = false) {
            visited.clear()
            paint {
                list("items", "Items", 30, selected, Size(height = height)) { index ->
                    visited += index
                    ListRow("row$index", "Row $index") {
                        selected = index
                        events += "$label $index"
                    }
                }
                tail(abort)
            }
        }
        draw("old", 0.0)
        assertTrue(page.key(Key("end")))
        assertEquals(29, selected)
        val height = 3 * theme.sizes.row
        assertFailsWith<IllegalStateException> { draw("partial", height, abort = true) }
        assertEquals(listOf(27, 28, 29), visited)
        draw("retry", height)
        assertEquals(listOf(27, 28, 29), visited)
        assertTrue(page.key(Key("space")))
        assertEquals(listOf("old 29", "retry 29"), events)
    }
}

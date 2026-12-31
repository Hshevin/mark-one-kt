package io.github.hshevin.marki

import kotlin.test.*

class CommitEditingTest {
    private class Host : AutoCloseable {
        val area = Rect(0.0, 0.0, 460.0, 320.0)
        val slot = Rect(16.0, 12.0, 240.0, 42.0)
        val button = Rect(16.0, 108.0, 220.0, 34.0)
        val style = FieldStyle(false, palette.surface, palette.text)
        var composing = false
        var final: String? = null
        var duringEnd = {}
        var ends = 0
        var paints = 0
        var draw: Scene.() -> Unit = {}
        val surface: Surface = Surface(object : SurfacePeer {
            override val composing get() = this@Host.composing
            override fun redraw() {}
            override fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle) = true
            override fun place(box: Rect, style: FieldStyle) {}
            override fun copy(text: String) = false
            override fun endEdit(): String? { ends++; duringEnd(); return final }
        }, object : SurfaceContent {
            override fun activate(hit: Hit) {
                assertTrue(hit in surface.targets, "Must deliver the current registered hit")
                hit.run()
            }
        })
        init {
            surface.enableSemantics()
            surface.refreshForInput = ::frame
        }
        fun frame() = surface.frame(1.0) { hits, over, held ->
            paints++
            val scene = Scene(TestCanvas(), palette, 1.0, hits, over, held)
            surface.describe(scene, area) { scene.draw() }
        }
        fun click(id: String, reader: Boolean) {
            if (reader) surface.perform(surface.semantics.nodes.single { it.info.id == id }.serial, Act.PRESS)
            else {
                val at = surface.targets.single { it.id == id }.at.center
                surface.press(at)
                surface.release(at)
            }
        }
        override fun close() = surface.close()
    }

    @Test fun transientEditorCommitsTheFinalNativeTextBeforeOpeningTheNextField() = Host().use { h ->
        val log = mutableListOf<String>()
        val body = TextField("editor", "Body", multiline = true)
        val title = TextField("editor", "Title", "Old", onEnd = {
            log += "end"
            h.surface.invalidate()
        }, onSubmit = {
            log += "submit"
            h.surface.focus(body, h.slot, h.style)
        }) {
            log += it
            h.surface.invalidate()
        }
        h.draw = { h.surface.focused?.let { h.surface.field(this, it, h.slot, h.style) } }
        h.surface.focus(title, h.slot, h.style)
        h.frame()
        h.final = "新标题"
        h.composing = true
        assertFalse(h.surface.key(Key("enter")))
        h.composing = false
        assertTrue(h.surface.key(Key("enter")))
        assertEquals(listOf("新标题", "end", "submit"), log)
        assertSame(body, h.surface.editing)
        assertEquals(1, h.ends)
    }

    @Test fun firstClickAfterAnImmediateEditorUsesTheFinalCommandLayout() = Host().use { h ->
        val log = mutableListOf<String>()
        val field = TextField("transient", "Edit", onEnd = { h.surface.invalidate() })
        h.draw = {
            if (h.surface.focused === field) {
                h.surface.field(this, field, h.slot, h.style)
                item("other", h.button, "Different", role = Role.BUTTON) { fail("transferred old position") }
            } else item("start", h.slot, "Start", role = Role.BUTTON) {
                h.surface.focus(field, h.slot, h.style)
                h.surface.invalidate()
            }
            val at = if (h.surface.focused == null) h.button else h.button.translate(0.0, 48.0)
            item("add", at, "Add", role = Role.BUTTON) { log += "added" }
        }
        h.frame()
        h.click("start", false)
        assertSame(field, h.surface.editing)
        assertEquals(h.button.translate(0.0, 48.0), h.surface.targets.single { it.id == "add" }.at)
        h.click("add", false)
        assertEquals(listOf("added"), log)
        assertEquals(1, h.ends)
    }

    @Test fun committedEditMayMoveTheValidatedButtonButNeverTransfersToTheOneUnderThePointer() {
        for (reader in listOf(true, false)) Host().use { h ->
            val log = mutableListOf<String>()
            val input = TextField("body", "Body", multiline = true, onEnd = { h.surface.invalidate() }) {
                log += it
                h.surface.invalidate()
            }
            h.draw = {
                val editing = h.surface.focused === input
                if (editing) h.surface.field(this, input, h.slot, h.style)
                else item("other", h.button, "Other", role = Role.BUTTON) { fail("The original release moved to a sibling") }
                val frame = h.paints
                item("answer", if (editing) h.button else h.slot, "Answer", role = Role.BUTTON, subject = "doc") {
                    assertEquals(h.paints, frame)
                    log += "answer"
                }
            }
            h.surface.focus(input, h.slot, h.style)
            h.frame()
            h.final = "正文"
            h.click("answer", reader)
            assertEquals(listOf("正文", "answer"), log)
        }
    }

    @Test fun anExplicitDoneButtonBelongsToOneEditAndCanDisappearWithIt() {
        for (reader in listOf(true, false)) Host().use { h ->
            val log = mutableListOf<String>()
            val input = TextField("text", "Details", multiline = true,
                onSubmit = { log += "submit" }, onEnd = { log += "end"; h.surface.invalidate() }) {
                log += it
                h.surface.invalidate()
            }
            h.draw = {
                if (h.surface.focused === input) {
                    h.surface.field(this, input, h.slot, h.style)
                    submitItem("done", h.button, "Done", input)
                }
            }
            h.surface.focus(input, h.slot, h.style)
            h.frame()
            val stale = h.surface.semantics.nodes.single { it.info.id == "done" }.serial
            h.surface.press(h.button.center)
            h.surface.finishText()
            h.surface.focus(input, h.slot, h.style)
            h.frame()
            h.surface.release(h.button.center)
            assertFalse(h.surface.perform(stale, Act.PRESS))
            assertSame(input, h.surface.focused)
            assertEquals(listOf("end"), log)
            h.final = "final"
            h.click("done", reader)
            assertEquals(listOf("end", "final", "end", "submit"), log)
            assertNull(h.surface.focused)
            h.frame()
            assertTrue(h.surface.targets.isEmpty())
        }
    }

    @Test fun anEditCannotFollowAChangedRoleSubjectLayerOrAmbiguousAction() {
        for (mode in listOf("role", "subject", "modal", "duplicate", "removed", "deferred")) Host().use { h ->
            val field = TextField("field", "Name", onEnd = { h.surface.invalidate() })
            h.draw = {
                val editing = h.surface.focused != null
                if (editing) h.surface.field(this, field, h.slot, h.style)
                if (!editing && mode == "modal") modal()
                fun draw(at: Rect) = item("item", at, "Save", role = if (!editing && mode == "role") Role.ITEM else Role.BUTTON,
                    subject = if (!editing && mode == "subject") "next" else "original") { fail(mode) }
                if (editing || mode != "removed") draw(if (editing) h.button else h.slot)
                if (!editing && mode == "duplicate") draw(h.slot.translate(0.0, 42.0))
            }
            if (mode == "deferred") h.surface.refreshForInput = null
            h.surface.focus(field, h.slot, h.style)
            h.frame()
            h.click("item", false)
            assertEquals(1, h.ends)
        }
    }

    @Test fun aMountedEditorSubmitsOnlyWhenItsExactRegistrationSurvivesTheFinalChange() {
        for (mode in listOf("stay", "replace", "scope", "remove", "refocus", "close")) Host().use { h ->
            val replacement = TextField("edit", "Other")
            var done = false
            var submits = 0
            val field = TextField("edit", "Edit", onEnd = {
                if (done) return@TextField
                done = true
                if (mode == "refocus") h.surface.focus(replacement, h.slot, h.style)
                if (mode == "close") h.surface.close()
                h.surface.invalidate()
            }, onSubmit = { submits++ })
            h.draw = {
                if (!done || mode != "remove") scope(if (done && mode == "scope") "b" else "a") {
                    h.surface.field(this, if (done && mode == "replace") replacement else field, h.slot, h.style)
                }
            }
            h.frame()
            h.surface.focus(field)
            h.frame()
            assertTrue(h.surface.key(Key("enter")))
            assertEquals(if (mode == "stay") 1 else 0, submits, mode)
        }
    }
}

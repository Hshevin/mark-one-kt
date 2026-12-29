package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.test.*

class ColorPickerTest {
    private val initial = Rgba(14, 10, 125, 70)
    private val area = Rect(11.0, 13.0, 298.0, 344.0)

    @Test fun inputAndPreviewHaveNoImplicitCommit() {
        val previews = mutableListOf<Rgba>()
        val confirmed = mutableListOf<Rgba>()
        var cancelled = 0
        val picker = ColorPickerState(initial, { previews += it }, { cancelled++ }) { confirmed += it }
        assertEquals("#460E0A7D", picker.text(ColorInput.HEX))
        assertTrue(picker.edit(ColorInput.HEX, " #aAbBFF  "))
        assertEquals(Rgba(170, 187, 255, 70), picker.draft)
        assertTrue(picker.edit(ColorInput.HEX, "001122ff"))
        assertEquals(Rgba(17, 34, 255, 0), picker.draft)
        assertTrue(picker.edit(ColorInput.ALPHA, "235"))
        assertEquals("#EB1122FF", picker.text(ColorInput.HEX))
        assertEquals(initial, picker.value)
        assertTrue(confirmed.isEmpty())
        assertFalse(picker.key(Key("enter", command = true)))
        assertTrue(picker.key(Key("escape")))
        assertEquals(initial, picker.draft)
        assertEquals(initial, previews.last())
        assertEquals(1, cancelled)
        picker.preview(Rgba(0, 0, 255, 255))
        assertTrue(picker.key(Key("enter")))
        assertEquals(listOf(Rgba(0, 0, 255)), confirmed)
        picker.preview(initial)
        picker.cancel()
        assertEquals(confirmed.single(), picker.draft)
        assertFailsWith<IllegalArgumentException> { picker.reset(initial.copy(g = -1)) }
        assertFailsWith<IllegalArgumentException> { picker.preview(initial.copy(a = 256)) }
        assertEquals(confirmed.single(), picker.draft)
    }

    @Test fun malformedChannelsStayEditableAndBlockConfirmation() {
        val picker = ColorPickerState(initial)
        for (bad in listOf("FF", "+FAABB", "##123456", "0xAABBCC", "12345*", "#ABCDE", "-0FF00", "")) {
            assertFalse(picker.edit(ColorInput.HEX, bad), bad)
            assertEquals(bad, picker.text(ColorInput.HEX))
            assertFalse(picker.confirm())
        }
        for (bad in listOf("1.0", "256", "-1", "999999999999999", "+1", "  ", "1a")) {
            assertFalse(picker.edit(ColorInput.RED, bad), bad)
            assertEquals(initial, picker.draft)
        }
        assertFalse(picker.edit(ColorInput.ALPHA, "-1"))
        assertTrue(picker.edit(ColorInput.GREEN, "77"))
        assertFalse(picker.confirm())
        assertTrue(picker.edit(ColorInput.HEX, "#112233"))
        assertTrue(picker.invalid(ColorInput.ALPHA))
        assertFalse(picker.confirm())
        assertTrue(picker.edit(ColorInput.HEX, "#80112233"))
        assertTrue(picker.confirm())
        assertEquals(Rgba(17, 34, 51, 128), picker.value)
        for (input in ColorInput.entries.drop(1)) for (n in 0..255) {
            assertTrue(picker.edit(input, n.toString()))
            assertEquals(n, picker.draft.channel(input))
            assertEquals(picker.draft, Rgba.fromHex(picker.text(ColorInput.HEX)))
        }
    }

    @Test fun borrowedCanvasUsesClippedHostCoordinatesAndReversibleCapture() {
        val picker = ColorPickerState(initial)
        val controls = Controls {}
        var request: Pair<ColorInput, Rect>? = null
        controls.enableSemantics()
        val host = Rect(0.0, 0.0, 380.0, 400.0)
        val clip = Rect(7.0, 17.0, 280.0, 370.0)
        fun draw() {
            val scene = controls.scene(MeasuredCanvas(), Scheme.dark.colors(), 1.25)
            controls.describe(scene, host) {
                scene.inside(clip) {
                    scene.colorPicker("ink", area, picker) { input, at -> request = input to at }
                }
            }
        }
        fun node(id: String) = controls.semantics.nodes.single { it.info.id == "ink/$id" }
        draw()
        val hex = node("HEX").info.at
        assertEquals(clip.right, hex.right)
        assertTrue(controls.press(hex.center))
        controls.release(hex.center)
        assertEquals(ColorInput.HEX to hex, request)
        assertFalse(controls.press(Pt.ZERO))
        assertTrue(controls.perform(node("HEX").serial, Act.SET_TEXT, "#01"))
        draw()
        assertFalse(node("confirm").info.enabled)
        val track = node("ALPHA.track").info.at
        assertTrue(controls.press(track.center))
        assertEquals(128, picker.draft.a)
        draw()
        controls.move(Pt(999.0, 999.0))
        assertEquals(255, picker.draft.a)
        controls.cancel()
        assertEquals(initial, picker.draft)
        assertEquals("#01", picker.text(ColorInput.HEX))
        picker.edit(ColorInput.HEX, "2288ff")
        draw()
        assertTrue(controls.press(track.center))
        controls.move(Pt.ZERO)
        controls.release(Pt.ZERO)
        assertEquals(0, picker.draft.a)
        assertEquals(initial, picker.value)
        draw()
        val alpha = node("ALPHA.track")
        assertEquals(Axis.HORIZONTAL, alpha.info.range?.orientation)
        assertTrue(controls.perform(alpha.serial, Act.INCREMENT))
        assertTrue(controls.perform(alpha.serial, Act.INCREMENT))
        assertEquals(2, picker.draft.a)
        assertFalse(controls.perform(alpha.serial, Act.SET_VALUE, "256"))
        assertTrue(controls.perform(alpha.serial, Act.SET_VALUE, "120"))
        draw()
        assertTrue(controls.perform(node("confirm").serial, Act.PRESS))
        assertEquals(Rgba(34, 136, 255, 120), picker.value)
        draw()
        assertFalse(controls.perform(alpha.serial, Act.INCREMENT))
    }

    @Test fun replacedSubjectsNeverReceiveOldReleasesOrText() {
        val picker = ColorPickerState(initial) { fail("stale confirmation") }
        val controls = Controls {}
        fun draw() {
            controls.scene(MeasuredCanvas(), Scheme.light.colors(), 2.0).colorPicker("a", area, picker)
        }
        draw()
        val old = picker.field(ColorInput.RED)
        val point = controls.hits.single { it.id == "a/confirm" }.at.center
        controls.press(point)
        val next = Rgba(17, 18, 19, 20)
        picker.reset(next)
        old.update("11")
        old.onSubmit()
        draw()
        controls.release(point)
        assertEquals(next, picker.value)
        val rail = controls.hits.single { it.id == "a/GREEN.track" }.at
        controls.press(rail.center)
        picker.reset(initial)
        draw()
        controls.move(rail.topLeft)
        controls.cancel()
        assertEquals(initial, picker.draft)
    }
    @Test fun nativeFieldsRouteEscapeAndEnterToTheCurrentPickerOnly() {
        val confirmations = mutableListOf<Rgba>()
        val events = mutableListOf<String>()
        val picker = ColorPickerState(initial, onCancel = { events += "cancel" }) { confirmations += it }
        var currentToken = 0
        var final: String? = null
        val peer = object : SurfacePeer {
            override fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle): Boolean {
                events += field.label
                currentToken = token
                return true
            }
            override fun endEdit() = final.also { final = null }
            override fun place(box: Rect, style: FieldStyle) {}
            override fun redraw() {}
            override fun copy(text: String) = fail("picker must not access clipboard")
        }
        val host = Surface(peer)
        val ui = UiState(host)
        host.attach(ui)
        host.enableSemantics()
        fun paint() = host.frame(1.25) { hits, hover, pressed ->
            val scene = Scene(MeasuredCanvas(), Scheme.dark.colors(), 1.25, hits, hover, pressed)
            host.describe(scene, area) { ui.paint(scene, area, Theme(true)) { colorPicker("ink", picker) } }
        }
        fun click(id: String) {
            val point = host.targets.single { it.id == "ink/$id" }.at.center
            host.press(point)
            host.release(point)
            paint()
        }
        try {
            paint()
            assertEquals(5, host.semantics.nodes.count { it.info.role == Role.FIELD })
            click("HEX")
            assertSame(picker.field(ColorInput.HEX), host.editing)
            host.changed(currentToken, "#008080")
            paint()
            assertFalse(host.key(Key("escape"), composing = true))
            assertEquals(Rgba(0, 128, 128, 70), picker.draft)
            assertTrue(host.key(Key("escape")))
            assertNull(host.editing)
            assertEquals(initial, picker.draft)
            assertEquals(listOf("十六进制颜色", "cancel"), events)
            paint()
            click("RED")
            host.changed(currentToken, "27")
            paint()
            assertTrue(host.key(Key("tab")))
            paint()
            assertSame(picker.field(ColorInput.GREEN), host.editing)
            assertTrue(confirmations.isEmpty())
            final = "174"
            assertTrue(host.key(Key("enter")))
            assertEquals(Rgba(27, 174, 125, 70), confirmations.single())
            paint()
            click("BLUE")
            host.changed(currentToken, "300")
            paint()
            assertTrue(host.key(Key("enter")))
            assertEquals(1, confirmations.size)
            assertFalse(picker.valid)
            paint()
            click("cancel")
            assertTrue(picker.valid)
            assertEquals(picker.value, picker.draft)
            val track = host.targets.single { it.id == "ink/GREEN.track" }.at
            host.press(track.center)
            host.move(Pt.ZERO)
            host.release(Pt.ZERO)
            paint()
            assertEquals(0, picker.draft.g)
            host.press(track.center)
            host.move(Pt(600.0, 600.0))
            assertEquals(255, picker.draft.g)
            assertTrue(host.key(Key("escape")))
            paint()
            assertEquals(0, picker.draft.g)
            click("confirm")
            assertEquals(0, picker.value.g)
            assertEquals(2, confirmations.size)
        } finally { host.close() }
    }
}

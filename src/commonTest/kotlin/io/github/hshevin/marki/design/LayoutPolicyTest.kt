package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.test.*

class LayoutPolicyTest {
    private val theme = Theme(false)
    private val canvas = object : Canvas by MeasuredCanvas(), TextMeasurementCanvas {
        override val textMeasurementKey: Any = "same"
    }

    private fun draw(width: Double, policy: LayoutPolicy, height: Double = 500.0): Trace {
        val scene = Scene(canvas, theme.palette.colors(), 1.25, mutableListOf(), null, null)
        val trace = Trace()
        UiState().paint(scene, Rect(9.0, 7.0, width, height), theme, trace) {
            layout("container", policy) {
                text("words", "Width dependent paragraph ".repeat(5))
                button("ok", "Apply") {}
            }
        }
        return trace
    }

    @Test fun childWidthsDriveRealTextHeightsAndFinalPlacement() {
        val policy = LayoutPolicy { scope ->
            val first = scope.measure(0, scope.width * .6)
            val second = scope.measure(1, scope.width * .4)
            LayoutResult(maxOf(first, second)) {
                place(1, 0.0, 0.0)
                place(0, childWidth(1), 0.0)
            }
        }
        val wide = draw(700.0, policy)
        val narrow = draw(260.0, policy)
        assertTrue(narrow["words"].h > wide["words"].h)
        assertEquals(narrow["ok"].right, narrow["words"].left)
        assertEquals(narrow["container"].right, narrow["words"].right)
        assertEquals(9.0, narrow["ok"].x)
        assertEquals(7.0, narrow["ok"].y)
        assertEquals(104.0, narrow["ok"].w)
        assertEquals(narrow["words"].h, narrow["container"].h)
    }

    @Test fun twoWidthScrollPassExpiresEveryBorrowedScope() {
        val widths = mutableListOf<Double>()
        lateinit var savedChildren: LayoutChildren
        lateinit var savedMeasure: LayoutMeasure
        lateinit var savedPlace: LayoutPlacement
        val policy = object : LayoutPolicy {
            override fun intrinsic(children: LayoutChildren): LayoutWidth {
                savedChildren = children
                return super.intrinsic(children)
            }
            override fun measure(scope: LayoutMeasure): LayoutResult {
                widths += scope.width
                savedMeasure = scope
                val h = scope.measure(0, scope.width)
                val next = scope.measure(1, scope.width)
                return LayoutResult(h + next) {
                    savedPlace = this
                    place(0, 0.0, 0.0)
                    place(1, 0.0, h)
                }
            }
        }
        draw(220.0, policy, 60.0)
        assertEquals(listOf(220.0, 210.0), widths)
        assertFailsWith<IllegalStateException> { savedChildren.size(0) }
        assertFailsWith<IllegalStateException> { savedMeasure.measure(0, 12.0) }
        assertFailsWith<IllegalStateException> { savedPlace.place(0, 0.0, 0.0) }
    }

    @Test fun nestedMeasurementAndPlacementCannotReenterAParent() {
        lateinit var parentFlow: LayoutMeasure
        lateinit var parentPlacement: LayoutPlacement
        var checked = 0
        val parent = LayoutPolicy { outer ->
            parentFlow = outer
            val h = outer.measure(0, outer.width)
            LayoutResult(h) {
                parentPlacement = this
                place(0, 0.0, 0.0)
            }
        }
        val child = LayoutPolicy { inner ->
            assertFailsWith<IllegalStateException> { parentFlow.measure(0, inner.width) }
            checked++
            LayoutResult(20.0) {
                assertFailsWith<IllegalStateException> { parentPlacement.place(0, 0.0, 0.0) }
                checked++
            }
        }
        val scene = Scene(canvas, theme.palette.colors(), 1.25, mutableListOf(), null, null)
        UiState().paint(scene, Rect(0.0, 0.0, 100.0, 200.0), theme) {
            layout("outer", parent) { layout("inner", child) {} }
        }
        assertEquals(2, checked)
    }

    @Test fun malformedPoliciesAreRejectedBeforePublication() {
        val bad = listOf<LayoutPolicy>(
            LayoutPolicy { s -> s.measure(0, -1.0); error("unreachable") },
            LayoutPolicy { s -> s.measure(0, Double.NaN); error("unreachable") },
            LayoutPolicy { s -> s.measure(0, s.width + 5); error("unreachable") },
            LayoutPolicy { s -> s.measure(0, s.width); s.measure(0, s.width); error("unreachable") },
            LayoutPolicy { s -> s.measure(0, s.width); LayoutResult(0.0) {} },
            LayoutPolicy { s -> s.indices.forEach { s.measure(it, s.width) }; LayoutResult(50.0) {} },
            LayoutPolicy { s ->
                s.indices.forEach { s.measure(it, s.width) }
                LayoutResult(50.0) { place(0, 0.0, 0.0); place(0, 0.0, 0.0) }
            },
            LayoutPolicy { s ->
                s.indices.forEach { s.measure(it, s.width) }
                LayoutResult(50.0) { place(0, 0.0, Double.POSITIVE_INFINITY) }
            },
        )
        for (policy in bad) assertFailsWith<IllegalArgumentException> { draw(320.0, policy) }
        assertFailsWith<IllegalArgumentException> { LayoutWidth(10.0, 11.0) }
        assertFailsWith<IllegalArgumentException> { LayoutResult(Double.NaN) {} }
    }

    @Test fun placementStateSurvivesWarmFramesAndARevertedFailure() {
        val x = stateOf(4.0)
        val ui = UiState()
        val hits = mutableListOf<Hit>()
        var placements = 0
        var abort = false
        var saved: LayoutPlacement? = null
        val policy = LayoutPolicy { scope ->
            val h = scope.measure(0, 100.0)
            LayoutResult(h) {
                placements++
                saved = this
                place(0, x.value, 0.0)
                if (abort) error("placement failed")
            }
        }
        fun render() {
            hits.clear()
            val scene = Scene(canvas, theme.palette.colors(), 1.25, hits, null, null)
            ui.paint(scene, Rect(10.0, 5.0, 220.0, 100.0), theme) {
                region("fixed", Unit) {
                    layout("rail", policy) { button("ok", "Confirm") {} }
                }
            }
        }
        render()
        render()
        assertEquals(1, placements)
        assertEquals(14.0, hits.single().at.x)
        x.value = 79.0
        abort = true
        assertFailsWith<IllegalStateException> { render() }
        assertFailsWith<IllegalStateException> { saved!!.size(0) }
        assertTrue(hits.isEmpty())
        abort = false
        render()
        assertEquals(89.0, hits.single().at.x)
        assertEquals(3, placements)
        ui.clear()
    }

    @Test fun clippedControlsKeepReaderAndPointerGeometryTogether() {
        val controls = Controls {}
        controls.enableSemantics()
        val scene = controls.scene(canvas, theme.palette.colors(), 1.25)
        val box = Rect(50.0, 24.0, 400.0, 220.0)
        val policy = LayoutPolicy { s ->
            s.measure(0, 80.0)
            s.measure(1, 80.0)
            LayoutResult(36.0) { place(0, -20.0, 0.0); place(1, 0.0, 45.0) }
        }
        controls.describe(scene, box) {
            UiState().paint(scene, box, theme) {
                layout("rail", policy) {
                    button("half", "Partially visible") {}
                    button("gone", "Outside") {}
                }
            }
        }
        val hit = controls.hits.single()
        assertEquals("half", hit.id)
        assertEquals(50.0, hit.at.x)
        assertEquals(60.0, hit.at.w)
        assertEquals(hit.at, controls.semantics.nodes.single().info.at)
    }
}

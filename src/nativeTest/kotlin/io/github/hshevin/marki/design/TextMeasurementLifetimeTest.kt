@file:OptIn(kotlin.experimental.ExperimentalNativeApi::class, kotlin.native.runtime.NativeRuntimeApi::class,
    kotlin.native.concurrent.ObsoleteWorkersApi::class)

package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.native.concurrent.*
import kotlin.native.ref.WeakReference
import kotlin.native.runtime.GC
import kotlin.test.*

class TextMeasurementLifetimeTest {
    private class Source(override val textMeasurementKey: Any, val factor: Double = 1.0) :
        Canvas by LayoutCanvas, TextMeasurementCanvas {
        var calls = 0
        override fun labelWidth(words: String, size: Double, strong: Boolean): Double {
            calls++
            return words.length * size * factor
        }
        fun scene() = Scene(this, Scheme.light.colors(), 1.0, mutableListOf(), null, null)
    }

    private fun exercise(state: UiState): List<WeakReference<out Any>> {
        val source = Source(Any())
        val scene = source.scene()
        val short = charArrayOf('4', '2').concatToString()
        val paragraph = CharArray(52) { ('一'.code + it).toChar() }.concatToString()
        val editor = TextField("input", "Enter", short)
        state.paint(scene, Rect(0.0, 0.0, 145.0, 260.0), Theme(false)) {
            // Even an ordinary label supplied by the caller, outside a field, is only a weak key.
            text("short", short)
            text("paragraph", paragraph)
            textField(editor)
        }
        return listOf(WeakReference(short), WeakReference(paragraph), WeakReference(editor),
            WeakReference(scene), WeakReference(source))
    }

    @Test fun liveRegionDoesNotKeepTheLastTextSourceSceneOrEditorAlive() {
        val state = UiState()
        val references = exercise(state)
        assertEquals(2, state.textMeasurements.count)
        GC.collect()
        for (ref in references) assertNull(ref.get())
        state.clear()
        assertEquals(0, state.textMeasurements.count)
    }

    @Test fun sequentialWorkerHandoffsCannotShareAnAdvanceEvenWithTheSameFontToken() {
        val cache = TextMeasurements()
        val token = Any()
        val main = Source(token)
        val scene = main.scene()
        val style = Theme(false).type.body
        cache.within(scene, null) {
            repeat(2) { assertEquals(14.0, scene.measure("W", style)) }
        }
        assertEquals(1, main.calls)
        val worker = Worker.start()
        try {
            val result = worker.execute(TransferMode.SAFE, { cache to token }) { (cache, token) ->
                val source = Source(token, 2.0)
                val scene = source.scene()
                var width = 0.0
                cache.within(scene, null) {
                    repeat(2) { width = scene.measure("W", Theme(false).type.body) }
                }
                width to source.calls
            }.result
            assertEquals(28.0 to 1, result)
        } finally { worker.requestTermination().result }
        cache.within(scene, null) { assertEquals(14.0, scene.measure("W", style)) }
        assertEquals(2, main.calls)
    }
}

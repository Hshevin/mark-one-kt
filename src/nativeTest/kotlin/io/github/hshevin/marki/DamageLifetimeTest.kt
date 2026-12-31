@file:OptIn(kotlin.native.runtime.NativeRuntimeApi::class, kotlin.experimental.ExperimentalNativeApi::class)

package io.github.hshevin.marki

import kotlin.native.ref.WeakReference
import kotlin.native.runtime.GC
import kotlin.test.*

class DamageLifetimeTest {
    private val bounds = Rect(0.0, 0.0, 420.0, 300.0)
    private val label = Rect(315.0, 16.0, 60.0, 24.0)
    private val change = Rect(4.0, 12.0, 30.0, 24.0)

    private fun labelValue() = (0..25).joinToString("") { ('a' + it).toString() }

    private fun draw(trace: PaintTrace): WeakReference<String> {
        val value = labelValue()
        trace.paint(bounds, bounds, palette.surface)
        trace.paint(label, bounds, palette.text, PaintTrace.TEXT, 13.0, value)
        return WeakReference(value)
    }

    @Test fun aCollectedLineIsNotRetainedAndCannotCertifyUnchangedInk() {
        val old = PaintTrace(bounds, 1.0, palette, null)
        val words = draw(old)
        GC.collect()
        assertNull(words.get())
        val next = PaintTrace(bounds, 1.0, palette, null)
        draw(next)
        val requested = SurfaceDamage(change, true)
        next.extend(old, requested)
        val enlarged = assertNotNull(requested.request(old))
        assertTrue(enlarged.contains(label.center))
        assertTrue(enlarged.contains(change.center))
    }
}

@file:OptIn(kotlin.experimental.ExperimentalNativeApi::class)

package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.math.ceil
import kotlin.native.concurrent.ThreadLocal
import kotlin.native.ref.WeakReference

/** Comparable within one UiState. A missing key rules out reuse, including reuse of a laid-out subtree. */
internal data class TextMeasurementEnvironment(
    private val thread: Any, private val fonts: Any, private val density: Double,
)

internal fun Scene.textMeasurementEnvironment(host: Surface?): TextMeasurementEnvironment? {
    if (nativeSurface !== host || host?.closed == true || !density.isFinite() || density <= 0.0) return null
    val fonts = (canvas as? TextMeasurementCanvas)?.textMeasurementKey ?: return null
    return TextMeasurementEnvironment(Measuring.thread, fonts, density)
}

// Nodes get only a borrowed Scene. A nested region has its own cache and restores the outer pass on exit.
@ThreadLocal
private object Measuring {
    val thread = Any()
    var canvas: Canvas? = null
    var cache: TextMeasurements? = null
}

internal val Scene.textMeasurements: TextMeasurements?
    get() = if (measuringCanvas === Measuring.canvas) Measuring.cache else null

/** Store the two reflows with and without a scrollbar. Only offsets survive a pass. */
internal class MeasuredLabel(words: String, private val size: Double, private val strong: Boolean, val advance: Double) {
    private val text = WeakReference(words)
    private class Wrap(val width: Double, val ends: IntArray)
    private var first: Wrap? = null
    private var second: Wrap? = null

    fun matches(words: String, style: TextStyle) =
        size == style.size && strong == style.strong && text.get() == words

    fun breaks(width: Double): IntArray? = when (width) {
        first?.width -> first?.ends
        second?.width -> second?.ends
        else -> null
    }

    fun remember(width: Double, ends: IntArray) {
        second = first
        first = Wrap(width, ends)
    }
}

/** Bounded per region. A four-entry bucket bounds even an adversarial run of equal string hashes.
 * Weak keys allow the last copy of a dynamic label to die with its owner. No substring is retained. */
internal class TextMeasurements {
    companion object {
        const val CAPACITY = 512
        const val MAX_LENGTH = 256
        private const val WAYS = 4
    }

    private var entries: Array<MeasuredLabel?>? = null
    private var lifetime: Cancellation? = null
    private var active = false
    var environment: TextMeasurementEnvironment? = null
        private set
    val count get() = entries?.count { it != null } ?: 0

    fun within(scene: Scene, host: Surface?, draw: () -> Unit) {
        val previous = Measuring.cache
        val canvas = Measuring.canvas
        // A preview may re-enter this same region through an intermediate nested region.
        val nested = active
        val next = if (nested) null else scene.textMeasurementEnvironment(host)
        if (next != environment) {
            clear()
            environment = next
        }
        active = true
        Measuring.cache = if (next == null) null else this
        Measuring.canvas = scene.measuringCanvas
        var complete = false
        try {
            draw()
            complete = true
        } finally {
            active = nested
            Measuring.canvas = canvas
            Measuring.cache = previous
            if (!complete || host?.closed == true) clear()
            else if (host != null && entries != null && lifetime == null) lifetime = host.whenClosed(::clear)
        }
    }

    fun clear() {
        lifetime?.cancel()
        lifetime = null
        entries = null
        environment = null
    }

    fun lookup(scene: Scene, words: String, style: TextStyle): MeasuredLabel? {
        if (environment == null || words.length > MAX_LENGTH) return null
        val table = entries ?: arrayOfNulls<MeasuredLabel>(CAPACITY).also { entries = it }
        val hash = 31 * (31 * words.hashCode() + style.size.hashCode()) + style.strong.hashCode()
        val start = ((hash xor (hash ushr 16)) and (CAPACITY / WAYS - 1)) * WAYS
        var index = start
        while (index < start + WAYS) {
            val entry = table[index] ?: break
            if (entry.matches(words, style)) {
                promote(table, start, index, entry)
                return entry
            }
            index++
        }
        val measured = scene.labelWidth(words, style.size, style.strong)
        val result = MeasuredLabel(words, style.size, style.strong, ceil(measured ?: style.size * words.length))
        if (measured == null || !measured.isFinite() || measured < 0.0) clear()
        else promote(table, start, minOf(index, start + WAYS - 1), result)
        return result
    }

    private fun promote(table: Array<MeasuredLabel?>, start: Int, index: Int, entry: MeasuredLabel) {
        for (i in index downTo start + 1) table[i] = table[i - 1]
        table[start] = entry
    }
}

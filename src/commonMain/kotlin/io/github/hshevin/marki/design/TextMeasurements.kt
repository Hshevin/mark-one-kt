@file:OptIn(kotlin.experimental.ExperimentalNativeApi::class)

package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import io.github.hshevin.marki.spi.*
import kotlin.math.ceil
import kotlin.native.concurrent.ThreadLocal
import kotlin.native.ref.WeakReference

/** Comparable within one UiState. A missing key rules out reuse, including reuse of a laid-out subtree. */
internal data class TextMeasurementEnvironment(
    private val thread: Any, private val fonts: Any, private val density: Double, private val locale: Long,
)

internal fun Scene.textMeasurementEnvironment(host: Surface?): TextMeasurementEnvironment? {
    if (contentSurface !== host || host?.closed == true || !density.isFinite() || density <= 0.0) return null
    val fonts = textMetricsKey ?: return null
    return TextMeasurementEnvironment(Measuring.thread, fonts, density, MarkILocale.revision)
}

// Nodes get only a borrowed Scene. A nested region has its own cache and restores the outer pass on exit.
@ThreadLocal
private object Measuring {
    val thread = Any()
    val scope = MeasurementScope<TextMeasurements>()
}

internal val Scene.textMeasurements: TextMeasurements?
    get() = Measuring.scope[this]

/** Store the two reflows with and without a scrollbar. Only offsets survive a pass. */
internal class MeasuredLabel(words: String, style: TextStyle, val advance: Double, val hash: Int) {
    private val size = style.size
    private val strong = style.strong
    private val italic = style.italic
    private val text = WeakReference(words)
    private class Wrap(val width: Double, val ends: IntArray)
    private var first: Wrap? = null
    private var second: Wrap? = null

    fun matches(words: String, style: TextStyle) =
        size == style.size && strong == style.strong && italic == style.italic && text.get() == words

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
        // A preview may re-enter this same region through an intermediate nested region.
        val nested = active
        val next = if (nested) null else scene.textMeasurementEnvironment(host)
        if (next != environment) {
            clear()
            environment = next
        }
        active = true
        var complete = false
        try {
            Measuring.scope.within(scene, if (next == null) null else this, draw)
            complete = true
        } finally {
            active = nested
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
        val face = 31 * style.strong.hashCode() + style.italic.hashCode()
        val hash = 31 * (31 * words.hashCode() + style.size.hashCode()) + face
        val start = ((hash xor (hash ushr 16)) and (CAPACITY / WAYS - 1)) * WAYS
        var index = start
        while (index < start + WAYS) {
            val entry = table[index] ?: break
            if (entry.hash == hash && entry.matches(words, style)) {
                promote(table, start, index, entry)
                return entry
            }
            index++
        }
        val measured = scene.labelWidth(words, style.size, style.strong, style.italic)
        val result = MeasuredLabel(words, style, ceil(measured ?: style.size * words.length), hash)
        if (measured == null || !measured.isFinite() || measured < 0.0) clear()
        else promote(table, start, minOf(index, start + WAYS - 1), result)
        return result
    }

    private fun promote(table: Array<MeasuredLabel?>, start: Int, index: Int, entry: MeasuredLabel) {
        for (i in index downTo start + 1) table[i] = table[i - 1]
        table[start] = entry
    }
}

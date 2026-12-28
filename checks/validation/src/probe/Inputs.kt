@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlin.native.runtime.NativeRuntimeApi::class)

package validation

import io.github.hshevin.marki.*
import kotlinx.cinterop.*
import kotlin.native.runtime.GC
import kotlin.time.TimeSource
import validation.events.*

internal const val SIDE = 2048
internal const val PITCH = SIDE * 4 + 64
internal const val PIXELS = SIDE * SIDE * 4

internal fun measureTile(args: Array<String>) {
    require(args.size == 2)
    val sample = TileSample(args[0], args[1])
    if (sample.path == "inputs") {
        val bytes = sample.measure("generate") { sample.straightRgba() }
        for (y in listOf(0, 1, 55, 1024, 2047)) for (x in listOf(0, 60, 159, 2047)) {
            val index = (y * SIDE + x) * 4
            check(List(4) { bytes[index + it].toInt() and 255 } == sample.expected(x, y).toList())
            sample.checks++
        }
    } else sample.draw()
    sample.report()
}

/** Both import paths start with the same native, padded producer. No application dependencies. */
internal class TileSample(val path: String, val format: String) {
    private val transparent = format == "BGRA_PREMULTIPLIED"
    private val phases = mutableListOf<String>()
    var ordinal = 0
    var imports = 0
    var closed = 0
    var checks = 0
    var comparedBytes = 0

    init {
        require(path in listOf("inputs", "rgba", "native"))
        require(transparent || format == "BGRX")
    }

    // Asymmetric cells expose channel swaps, upside-down images, stale tiles and stride errors.
    // Multiples of three round-trip exactly at 1/3 and 2/3 opacity.
    fun expected(x: Int, y: Int, revision: Int = ordinal): Rgba {
        val u = x / 64
        val v = y / 32
        val a = if (transparent) 85 * ((u + 3 * v + revision) % 4) else 255
        if (a == 0) return Rgba(0, 0, 0, 0)
        return Rgba(3 * ((u * 7 + revision * 17 + 29) % 85), 3 * ((v * 5 + 13) % 85),
            3 * ((u + 2 * v + 3) % 85), a)
    }

    fun fill(base: CPointer<UByteVar>, pitch: Int) {
        check(pitch == PITCH)
        for (y in 0 until SIDE) {
            val row = checkNotNull(base + y * pitch)
            for (left in 0 until SIDE step 64) {
                val color = expected(left, y)
                val b = (color.b * color.a / 255).toUByte()
                val g = (color.g * color.a / 255).toUByte()
                val r = (color.r * color.a / 255).toUByte()
                for (x in left until left + 64) {
                    row[4 * x] = b
                    row[4 * x + 1] = g
                    row[4 * x + 2] = r
                    row[4 * x + 3] = if (transparent) color.a.toUByte() else (x + y).toUByte()
                }
            }
            for (i in SIDE * 4 until pitch) row[i] = 0xDAu
        }
    }

    /** The one visible full-tile conversion needed when starting from a native producer. */
    fun straightRgba(): ByteArray {
        val raw = nativeHeap.allocArray<UByteVar>(PITCH * SIDE)
        try {
            measure("produce") { fill(raw, PITCH) }
            return measure("to_rgba") {
                val bytes = ByteArray(PIXELS)
                for (y in 0 until SIDE) {
                    for (x in 0 until SIDE) {
                        val from = y * PITCH + x * 4
                        val to = (y * SIDE + x) * 4
                        val a = if (transparent) raw[from + 3].toInt() else 255
                        for (i in 0..2) bytes[to + i] = if (a == 0) 0 else (raw[from + 2 - i].toInt() * 255 / a).toByte()
                        bytes[to + 3] = a.toByte()
                    }
                    for (i in SIDE * 4 until PITCH) check(raw[y * PITCH + i].toInt() == 0xDA)
                }
                bytes
            }
        } finally { nativeHeap.free(raw) }
    }

    fun <T> measure(name: String, runs: Int = 1, block: () -> T): T {
        // Subsequent revisions exercise ownership. Keep them out of first-generation timing.
        if (ordinal != 0) return block()
        val cpu = probe_cpu_ns()
        val start = TimeSource.Monotonic.markNow()
        val result = block()
        val wall = start.elapsedNow().inWholeNanoseconds
        val used = probe_cpu_ns() - cpu
        check(cpu >= 0 && used >= 0)
        phases += """"$name":{"iterations":$runs,"wall_ns":$wall,"cpu_ns":$used,""" +
            """"peak_bytes":${probe_peak_bytes()},"rss_bytes":${probe_resident_bytes()}}"""
        return result
    }

    fun report() {
        val copy = if (path == "native") 0 else PIXELS
        val peak = probe_peak_bytes()
        val afterRelease = probe_resident_bytes()
        // Diagnostic only. Do not collect during the measured drawing or change its peak.
        GC.collect()
        val afterCollection = probe_resident_bytes()
        println("""TILE {"path":"$path","format":"$format","side":$SIDE,"pitch":$PITCH,""" +
            """"caller_conversion_bytes_per_tile":$copy,"imports":$imports,"closed":$closed,"checks":$checks,""" +
            """"compared_rgba_bytes":$comparedBytes,"peak_bytes":$peak,"end_rss_bytes":$afterRelease,"post_gc_rss_bytes":$afterCollection,""" +
            """"phases":{${phases.joinToString()}}}""")
    }
}

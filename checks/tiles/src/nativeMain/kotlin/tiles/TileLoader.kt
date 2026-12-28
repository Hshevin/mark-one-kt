@file:OptIn(kotlin.concurrent.atomics.ExperimentalAtomicApi::class, kotlinx.cinterop.ExperimentalForeignApi::class)

package tiles

import io.github.hshevin.marki.*
import kotlinx.cinterop.*
import kotlin.concurrent.atomics.AtomicReference
import kotlin.math.cos
import kotlin.math.sin

/** The event loop may stop after a worker publishes an image but before the UI takes it. */
internal class Delivery {
    private class Result(val image: RasterImage?)
    private val slot = AtomicReference<Result?>(null)
    private val consumed = Result(null)

    fun publish(image: RasterImage?): Boolean {
        if (slot.compareAndSet(null, Result(image))) return true
        image?.close()
        return false
    }

    fun take(): RasterImage? = slot.exchange(consumed)?.image
    fun cancel() = take()?.close()
}

/** A single in-flight job. After each completion choose from the latest viewport, not a FIFO. */
internal class TileLoader(
    private val tiles: TileSet, private val worker: SerialQueue, private val redraw: () -> Unit,
) : AutoCloseable {
    private var pending: Delivery? = null

    fun request() {
        if (pending != null) return
        val tile = tiles.next() ?: return
        val job = Delivery()
        pending = job
        worker.post {
            val image = runCatching { terrain(tile) }.onFailure {
                println("Tile (${tile.x}, ${tile.y}) failed with ${it.message}")
            }.getOrNull()
            if (job.publish(image)) MainLoop.post {
                if (job === pending) {
                    pending = null
                    tiles.accept(tile, job.take())
                    redraw()
                    request()
                }
            }
        }
    }

    override fun close() {
        pending?.cancel()
        pending = null
        tiles.close()
    }
}

private val bands = intArrayOf(0x12384b, 0x20586b, 0x347e89, 0x69aaa5, 0xa6cfb6, 0xf4dfae,
    0xe8c579, 0xd89961, 0xb76548, 0x894338, 0x67363a)

/** Generate an original contour map directly in padded, top-down BGRX rows. */
internal fun terrain(tile: Tile): RasterImage {
    val rowBytes = (tile.width * 4 + 63) and -64
    return RasterImage.fromNative(tile.width, tile.height, RasterFormat.BGRX, rowBytes) { base, stride ->
        val xWave = DoubleArray(tile.width) { col ->
            val x = (tile.x + col + 0.5) / tile.scale
            sin(x / 98.0) + 0.29 * cos(x / 35.0)
        }
        val cross = DoubleArray(tile.width) { cos((tile.x + it + 0.5) / (tile.scale * 42.0)) }
        val folds = DoubleArray(tile.width) { sin((tile.x + it + 0.5) / (tile.scale * 21.0)) }
        val pixels = base.reinterpret<IntVar>()
        for (y in 0 until tile.height) {
            val v = (tile.y + y + 0.5) / tile.scale
            val offset = y * (stride / 4)
            val ridge = cos(v / 71.0 + tile.revision * 0.6) + 0.43 * sin(v / 24.0)
            val slope = sin(v / 169.0) * 0.72
            val drift = sin(v / 38.0) * 0.6
            val detail = cos(v / 18.0) * 0.25
            for (x in 0 until tile.width) {
                val z = 5.5 + 2.15 * (ridge + xWave[x] * (1 + slope)) + drift * cross[x] + detail * folds[x]
                val band = z.toInt().coerceIn(0, bands.lastIndex)
                val edge = minOf(z - band, band + 1 - z)
                pixels[offset + x] = if (edge in 0.0..0.018) 0xf6edd6 else bands[band]
            }
        }
    }
}

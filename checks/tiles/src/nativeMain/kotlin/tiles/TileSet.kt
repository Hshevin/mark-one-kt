package tiles

import io.github.hshevin.marki.*
import kotlin.math.ceil
import kotlin.math.floor

/** A tile in physical pixels. Each set belongs to one content instance. */
internal data class Tile(
    val revision: Long, val scale: Double, val x: Int, val y: Int, val width: Int, val height: Int,
) {
    val world = Rect(x / scale, y / scale, width / scale, height / scale)
}

/**
 * UI-thread state for a finite, opaque image. Retain at most one previous zoom level as
 * a preview. The host chooses the pixel producer, content revision and size of the tile grid.
 */
internal class TileSet(width: Int, height: Int, private val tileSize: Int = 512) : AutoCloseable {
    private val extent = Rect(0.0, 0.0, width.toDouble(), height.toDouble())
    private var view: Rect? = null
    private var scale = 0.0
    private var revision = 0L
    private val current = mutableMapOf<Tile, RasterImage>()
    private val preview = mutableMapOf<Tile, RasterImage>()
    private val failed = mutableSetOf<Tile>()
    private var visible = emptySet<Tile>()
    private var wanted = emptySet<Tile>()
    private var closed = false

    init { require(width > 0 && height > 0 && tileSize in 1..2048) }

    val ready get() = visible.all { it in current }
    val missing get() = visible.count { it in failed }
    val count get() = current.size + preview.size
    val showingPreview get() = preview.isNotEmpty()
    fun next() = wanted.firstOrNull { it !in current && it !in failed }

    /** [area] is in unscaled world coordinates, [pixelsPerUnit] includes the monitor density. */
    fun update(area: Rect, pixelsPerUnit: Double, version: Long) {
        check(!closed)
        require(pixelsPerUnit.isFinite() && pixelsPerUnit > 0.0 &&
            maxOf(extent.w, extent.h) * pixelsPerUnit <= Int.MAX_VALUE)
        require(area.x.isFinite() && area.y.isFinite() && area.right.isFinite() && area.bottom.isFinite())
        val clipped = extent.intersection(area)
        if (clipped == view && scale == pixelsPerUnit && revision == version) return
        if (version != revision || clipped == null) {
            preview.discardAll()
            current.discardAll()
        } else if (scale != pixelsPerUnit && preview.keys.firstOrNull()?.scale == pixelsPerUnit) {
            // Reversing a zoom can make the retained images exact matches again.
            current.discardAll()
            current.putAll(preview)
            preview.clear()
        } else if (scale != pixelsPerUnit) {
            // On repeated zooms keep the last complete preview until its replacement is useful.
            if (ready || preview.isEmpty()) {
                preview.discardAll()
                preview.putAll(current)
                current.clear()
            } else current.discardAll()
        }
        view = clipped
        scale = pixelsPerUnit
        revision = version
        val plan = if (clipped == null) emptyList() else plan(clipped)
        visible = plan.filterTo(mutableSetOf()) { it.world.intersection(area) != null }
        wanted = plan.sortedWith(compareBy<Tile> { it !in visible }
            .thenBy { it.world.center.distanceTo(area.center) }).toCollection(linkedSetOf())
        failed.retainAll(wanted)
        current.discard { it !in wanted }
        if (ready) preview.discardAll()
        else preview.discard { clipped == null || it.world.intersection(clipped) == null }
    }

    /** Visit the visible grid and at most one extra ring. Right and bottom are exclusive. */
    private fun plan(viewport: Rect): List<Tile> {
        val margin = viewport.outset(minOf(viewport.w / 2, viewport.h / 2, tileSize / scale))
        val padded = checkNotNull(extent.intersection(margin))
        val width = ceil(extent.w * scale).toInt()
        val height = ceil(extent.h * scale).toInt()
        fun start(edge: Double) = floor(edge * scale).toInt() / tileSize * tileSize
        return buildList {
            for (y in start(padded.top) until ceil(padded.bottom * scale).toInt() step tileSize) {
                for (x in start(padded.left) until ceil(padded.right * scale).toInt() step tileSize) {
                    add(Tile(revision, scale, x, y, minOf(tileSize, width - x), minOf(tileSize, height - y)))
                }
            }
        }
    }

    /** Ownership transfers even for obsolete results. A failed tile waits for a new request. */
    fun accept(tile: Tile, image: RasterImage?) {
        if (closed || tile !in wanted || tile in current) {
            image?.close()
            return
        }
        if (image == null || image.isClosed || image.width != tile.width || image.height != tile.height) {
            image?.close()
            failed += tile
            return
        }
        failed -= tile
        current[tile] = image
        if (preview.isNotEmpty() && ready) preview.discardAll()
    }

    /** The host clips to the viewport. Repositioning or repainting never queues a duplicate job. */
    fun paint(draw: (RasterImage, Tile) -> Unit) {
        val area = view ?: return
        for ((tile, image) in preview) draw(image, tile)
        for ((tile, image) in current) if (tile.world.intersection(area) != null) draw(image, tile)
    }

    private inline fun MutableMap<Tile, RasterImage>.discard(remove: (Tile) -> Boolean) {
        val items = entries.iterator()
        while (items.hasNext()) {
            val (key, image) = items.next()
            if (remove(key)) {
                items.remove()
                image.close()
            }
        }
    }

    private fun MutableMap<Tile, RasterImage>.discardAll() = discard { true }

    override fun close() {
        closed = true
        view = null
        wanted = emptySet()
        visible = emptySet()
        failed.clear()
        preview.discardAll()
        current.discardAll()
    }
}

/** Place both exact tiles and preview images using the same current world-to-screen transform. */
internal fun Scene.drawTiles(tiles: TileSet, viewport: Rect, origin: Pt, zoom: Double) {
    // Snap shared edges once. Fractional zoom and monitor density must not open seams.
    inside(viewport) {
        tiles.paint { picture, tile ->
            fun screen(pixel: Int, start: Double) =
                kotlin.math.round((pixel / tile.scale - start) * zoom * density) / density
            val box = Rect.ltrb(screen(tile.x, origin.x), screen(tile.y, origin.y),
                screen(tile.x + tile.width, origin.x), screen(tile.y + tile.height, origin.y))
            image(picture, box)
        }
    }
}

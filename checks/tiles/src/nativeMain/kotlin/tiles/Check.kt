package tiles

import io.github.hshevin.marki.*

/** A deterministic client, independent of the rendering queue and of the native window loop. */
internal fun checkTiles() {
    val window = Rect(64.0, 64.0, 64.0, 64.0)
    val cache = TileSet(333, 297, 64)
    fun install(): RasterImage {
        val tile = checkNotNull(cache.next())
        return terrain(tile).also { cache.accept(tile, it) }
    }
    fun visible(): List<RasterImage> = buildList {
        cache.paint { image, _ -> check(!image.isClosed); add(image) }
    }
    cache.update(window, 1.0, 0)
    val first = checkNotNull(cache.next())
    check(first.world == window) // Prefetch is queued after all visible work.
    val old = install()
    check(cache.ready)
    while (cache.next() != null) install()
    check(cache.count == 9)
    cache.update(window, 1.0, 0)
    check(cache.next() == null && visible().single() === old)

    cache.update(window, 2.0, 0)
    val interrupted = install()
    cache.update(window, 1.0, 0)
    check(interrupted.isClosed && cache.ready && visible().single() === old && !cache.showingPreview)

    cache.update(window, 1.5, 0)
    check(cache.showingPreview && visible().single() === old)
    offscreen(96, 96) { canvas ->
        cache.paint { image, tile ->
            check(tile.world == window)
            canvas.image(image, Rect(0.0, 0.0, 96.0, 96.0), sampling = ImageSampling.NEAREST)
        }
    }.use { preview ->
        for (n in listOf(0, 17, 53, 95)) check(preview.pixel(n, n) == old.pixel((n * 2 + 1) / 3, (n * 2 + 1) / 3))
    }
    val partial = install()
    check(!cache.ready && !old.isClosed)
    val late = checkNotNull(cache.next())
    cache.update(window, 2.0, 0)
    check(partial.isClosed && !old.isClosed)
    val discarded = terrain(late)
    cache.accept(late, discarded)
    check(discarded.isClosed)
    repeat(4) { n ->
        check(checkNotNull(cache.next()).world.intersection(window) != null)
        install()
        check(old.isClosed == (n == 3))
    }
    check(cache.ready && visible().size == 4 && !cache.showingPreview)
    val before = visible()
    val outdated = checkNotNull(cache.next())
    cache.update(window, 2.0, 1)
    check(before.all { it.isClosed } && visible().isEmpty())
    val stale = terrain(outdated)
    cache.accept(outdated, stale)
    check(stale.isClosed)
    val failed = checkNotNull(cache.next())
    cache.accept(failed, null)
    check(cache.missing == 1 && cache.next() != failed)

    cache.update(Rect(320.0, 256.0, 50.0, 60.0), 1.0, 2)
    val edge = checkNotNull(cache.next())
    check(edge.width == 13 && edge.height == 41)
    val corner = install()
    check(corner.pixel(12, 40).a == 255)
    val waiting = checkNotNull(cache.next())
    cache.close()
    cache.close()
    check(corner.isClosed && cache.count == 0)
    val orphan = terrain(waiting)
    cache.accept(waiting, orphan)
    check(orphan.isClosed)

    val queue = SerialQueue("delivery-check")
    for (cancelFirst in listOf(true, false)) {
        val delivery = Delivery()
        if (cancelFirst) delivery.cancel()
        val produced = queue.run {
            terrain(first).also { check(delivery.publish(it) != cancelFirst) }
        }
        if (!cancelFirst) delivery.cancel()
        check(produced.isClosed && delivery.take() == null)
    }
    val large = TileSet(16_384, 16_384, 2048)
    large.update(Rect(512.0, 512.0, 256.0, 256.0), 1.0, 0)
    val key = checkNotNull(large.next())
    val tile = queue.run { terrain(key) }
    large.accept(key, tile)
    check(tile.width == 2048 && tile.height == 2048 && large.next() == null)
    repeat(32) { n ->
        large.update(Rect(512.0 + n, 512.0 + n, 256.0, 256.0), 1.0, 0)
        check(large.next() == null)
        large.paint { image, _ -> check(image === tile) }
    }
    large.close()
    check(tile.isClosed)
    for (scale in listOf(1.0, 1.25, 2.0)) checkStrips(scale)
    println("Tiles OK: visible first, preview, replacement, edge rows, cancellation, one 2048x2048 allocation for 32 pans")
}

/** Release all source tiles, repaint just a toolbar and compare every unmodified pixel. */
private fun checkStrips(scale: Double) {
    val size = (128 * scale).toInt()
    val bar = Rect(0.0, 0.0, 128.0, 16.0)
    val atlas = Rect(0.0, bar.bottom, bar.w, 112.0)
    val origin = Pt(33.25, 42.75)
    val zoom = 1.5
    val tiles = TileSet(600, 400, 64)
    tiles.update(Rect(origin.x, origin.y, atlas.w / zoom, atlas.h / zoom), zoom * scale, 1)
    while (!tiles.ready) {
        val tile = checkNotNull(tiles.next())
        tiles.accept(tile, terrain(tile))
    }
    val paper = Rgba(255, 0, 255)
    val dark = Rgba(19, 48, 60)
    OffscreenBuffer(size, size, scale).use { buffer ->
        buffer.paint { canvas ->
            canvas.fill(buffer.bounds, paper)
            val scene = Scene(canvas, palette(false), scale, mutableListOf(), null, null)
            scene.drawTiles(tiles, atlas, origin, zoom)
        }
        tiles.close()
        buffer.snapshot().use { original ->
            buffer.paint(bar) { canvas -> canvas.fill(buffer.bounds, dark) }
            buffer.finish().use { next ->
                for (y in 0 until size) for (x in 0 until size) {
                    val before = original.pixel(x, y)
                    if (y < bar.h * scale) {
                        check(before == paper && next.pixel(x, y) == dark)
                    } else {
                        check(before != paper && before == next.pixel(x, y)) { "Map seam or damaged pixel at $x,$y ×$scale" }
                    }
                }
            }
        }
    }
}

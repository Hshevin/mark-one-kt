@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki.scene3d

import io.github.hshevin.marki.*
import io.github.hshevin.marki.scene3d.native.*
import kotlinx.cinterop.*

private fun CPointer<ByteVar>?.verify() {
    if (this != null) error(toKString())
}

/** 同一实例串行使用。创建时上传模型，设备故障后关闭并重新构造。 */
class Renderer(model: Model) : AutoCloseable {
    private var handle: COpaquePointer? = null
    val samples: Int
    private val solid: List<Draw>
    private val transparent: List<Draw>
    private val floor: Draw
    internal val timing = DoubleArray(2)

    init {
        model.validate()
        val parts = model.parts + ground(model.bounds)
        val draws = parts.mapIndexed(::Draw)
        floor = draws.last()
        solid = draws.dropLast(1).filterNot { it.blend }
        transparent = draws.filter { it.blend }
        samples = memScoped {
            val ptr = alloc<COpaquePointerVar>()
            val count = alloc<IntVar>()
            mk3_open(ptr.ptr, parts.size, count.ptr).verify()
            handle = ptr.value
            count.value
        }
        try {
            parts.forEachIndexed(::upload)
        } catch (e: Throwable) {
            close()
            throw e
        }
    }

    private fun upload(id: Int, part: Part) {
        val mesh = part.mesh
        mesh.pack().usePinned { v ->
            mesh.indices.usePinned { i ->
                mk3_mesh(handle, id, v.addressOf(0), mesh.positions.size / 3, i.addressOf(0), mesh.indices.size).verify()
            }
        }
        part.material.maps.forEachIndexed { slot, map ->
            map?.rgba?.usePinned {
                mk3_map(handle, id, slot, map.width, map.height, it.addressOf(0),
                    map.wrapU.ordinal, map.wrapV.ordinal, if (map.linearFilter) 1 else 0).verify()
            }
        }
    }

    /** 返回独立图像。调用方负责缓存和关闭，可直接交给 Scene.image。 */
    fun render(camera: Camera, width: Int, height: Int, background: Rgba = Rgba(0, 0, 0, 0),
               grid: Boolean = false, wireframe: Boolean = false): RasterImage {
        val device = checkNotNull(handle) { "Renderer closed" }
        require(width in 1..8192 && height in 1..8192 && width * height <= 16_777_216) { "Invalid frame size" }
        val vp = camera.viewProjection(width.toFloat() / height)
        val eye = camera.eye()
        require(eye.all { it.isFinite() })
        val alpha = background.a / 255f
        val clear = with(background) { floatArrayOf(r * alpha / 255, g * alpha / 255, b * alpha / 255, alpha) }
        val ordered = transparent.sortedByDescending { it.depth(vp) }
        fun draw(d: Draw) {
            vp.copyInto(d.q)
            eye.copyInto(d.q, 32)
            d.q.usePinned {
                mk3_draw(device, d.id, it.addressOf(0), if (d.cull) 1 else 0,
                    if (d.blend) 1 else 0, if (wireframe && d !== floor) 1 else 0).verify()
            }
        }
        return RasterImage.fromNative(width, height, RasterFormat.BGRA_PREMULTIPLIED) { pixels, stride ->
            try {
                clear.usePinned { mk3_begin(device, width, height, it.addressOf(0)).verify() }
                if (grid) draw(floor)
                solid.forEach(::draw)
                ordered.forEach(::draw)
                timing.usePinned { mk3_read(device, pixels, stride, it.addressOf(0)).verify() }
            } catch (e: Throwable) {
                close()
                throw e
            }
        }
    }

    override fun close() {
        handle?.let { mk3_close(it) }
        handle = null
    }
}

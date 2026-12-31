@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlin.concurrent.atomics.ExperimentalAtomicApi::class)

package io.github.hshevin.marki.scene3d

import io.github.hshevin.marki.*
import io.github.hshevin.marki.scene3d.native.*
import kotlinx.cinterop.*
import kotlin.concurrent.atomics.AtomicInt

private fun CPointer<ByteVar>?.verify() {
    if (this != null) error(toKString())
}

/** 同一实例串行使用。创建时上传模型，设备故障后关闭并重新构造。 */
actual class Renderer internal constructor(model: Model, profileVendor: Int?) : AutoCloseable {
    actual constructor(model: Model) : this(model, null)

    internal val adapter: String
    private var handle: COpaquePointer? = null
    private enum class State { READY, DRAWING, CLOSED }
    private val state = AtomicInt(State.READY.ordinal)
    actual val samples: Int
    private val solid: List<Draw>
    private val transparent: List<Draw>
    private val floor: Draw
    internal enum class Fault { ALLOCATION, DEVICE_LOST }
    internal var fault: Fault? = null
    internal val timing = DoubleArray(2)

    init {
        val resources = model.validate()
        val parts = model.parts + ground(model.bounds)
        val centers = mutableMapOf<Mesh, FloatArray>()
        val draws = parts.mapIndexed { id, part -> Draw(id, part, centers) }
        floor = draws.last()
        solid = draws.dropLast(1).filterNot { it.blend }
        transparent = draws.filter { it.blend }
        val info = memScoped {
            val ptr = alloc<COpaquePointerVar>()
            val count = alloc<IntVar>()
            val name = if (profileVendor != null) allocArray<ByteVar>(512) else null
            mk3_open(ptr.ptr, parts.size, count.ptr, profileVendor ?: 0, name).verify()
            handle = ptr.value
            count.value to name?.toKString().orEmpty()
        }
        samples = info.first
        adapter = info.second
        try {
            parts.forEachIndexed { id, part -> upload(id, part, resources) }
        } catch (e: Throwable) {
            close()
            throw e
        }
    }

    private fun upload(id: Int, part: Part, resources: Resources) {
        val mesh = part.mesh
        val owner = resources.meshes[mesh] ?: id // Generated ground is outside the model budget.
        if (owner != id) mk3_share_mesh(handle, id, owner)
        else mesh.pack().usePinned { v ->
            mesh.indices.usePinned { i ->
                mk3_mesh(handle, id, v.addressOf(0), mesh.positions.size / 3, i.addressOf(0), mesh.indices.size).verify()
            }
        }
        part.material.maps.forEachIndexed { slot, map ->
            if (map == null) return@forEachIndexed
            val source = resources.textures.getValue(MapUse(map, slot == 0 || slot == 3))
            if (source.part != id || source.index != slot) {
                mk3_share_map(handle, id, slot, source.part, source.index)
            } else map.rgba.usePinned {
                mk3_map(handle, id, slot, map.width, map.height, it.addressOf(0),
                    map.wrapU.ordinal, map.wrapV.ordinal, if (map.linearFilter) 1 else 0).verify()
            }
        }
    }

    actual fun render(
        camera: Camera, width: Int, height: Int, background: Rgba, grid: Boolean, wireframe: Boolean,
    ): RasterImage {
        check(state.compareAndSet(State.READY.ordinal, State.DRAWING.ordinal)) {
            if (state.load() == State.CLOSED.ordinal) "Renderer closed" else "Renderer already in use"
        }
        try {
            return frame(camera, width, height, background, grid, wireframe)
        } finally {
            if (!state.compareAndSet(State.DRAWING.ordinal, State.READY.ordinal)) release()
        }
    }

    private fun frame(
        camera: Camera, width: Int, height: Int, background: Rgba, grid: Boolean, wireframe: Boolean,
    ): RasterImage {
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
                if (fault == Fault.ALLOCATION) error("GPU out of memory allocating render target")
                clear.usePinned { mk3_begin(device, width, height, it.addressOf(0)).verify() }
                if (grid) draw(floor)
                solid.forEach(::draw)
                ordered.forEach(::draw)
                if (fault == Fault.DEVICE_LOST) error("GPU device lost before readback")
                timing.usePinned { mk3_read(device, pixels, stride, it.addressOf(0)).verify() }
            } catch (e: Throwable) {
                close()
                throw e
            }
        }
    }

    actual override fun close() {
        if (state.exchange(State.CLOSED.ordinal) == State.READY.ordinal) release()
    }

    private fun release() {
        handle?.let { mk3_close(it) }
        handle = null
    }
}

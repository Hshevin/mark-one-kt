package io.github.hshevin.marki.scene3d

import io.github.hshevin.marki.RasterImage
import io.github.hshevin.marki.Rgba

/** 构造时校验并上传模型。同一实例串行渲染，设备故障后关闭并重新构造。 */
expect class Renderer(model: Model) : AutoCloseable {
    /** 实际采样数为 4 或 1。 */
    val samples: Int

    /** 返回独立图像。调用方负责缓存和关闭，可直接交给 Scene.image。 */
    fun render(
        camera: Camera, width: Int, height: Int, background: Rgba = Rgba(0, 0, 0, 0),
        grid: Boolean = false, wireframe: Boolean = false,
    ): RasterImage

    /** 可重复调用。尚未完成的帧退出时释放设备。 */
    override fun close()
}

package io.github.hshevin.marki.scene3d

import kotlin.math.*

/** 绕目标旋转，弧度制。零角从 +Z 看向原点。 */
data class Camera(
    val x: Float = 0f, val y: Float = 0f, val z: Float = 0f,
    val distance: Float = 4f, val yaw: Float = 0f, val pitch: Float = 0f,
    val verticalFov: Float = .7853982f, val near: Float = .01f, val far: Float = 1000f,
) {
    /** 列主序，近远裁剪面映射到 0 和 1。 */
    fun viewProjection(aspect: Float): FloatArray {
        require(aspect > 0 && aspect.isFinite() && near > 0 && far > near && distance > 0 &&
            verticalFov > 0 && verticalFov < PI.toFloat()) { "Invalid camera" }
        val f = 1f / tan(verticalFov / 2)
        val d = far / (near - far)
        val a = cos(yaw)
        val b = sin(yaw)
        val c = cos(pitch)
        val s = sin(pitch)
        val back = b * c * x + s * y + a * c * z + distance
        return floatArrayOf(
            a * f / aspect, -b * s * f, b * c * d, -b * c,
            0f, c * f, s * d, -s,
            -b * f / aspect, -a * s * f, a * c * d, -a * c,
            (b * z - a * x) * f / aspect, (b * s * x - c * y + a * s * z) * f, (near - back) * d, back,
        ).also { require(it.all(Float::isFinite) && far.isFinite()) { "Non-finite projection" } }
    }

    internal fun eye() = floatArrayOf(x + distance * sin(yaw) * cos(pitch),
        y + distance * sin(pitch), z + distance * cos(yaw) * cos(pitch))
}

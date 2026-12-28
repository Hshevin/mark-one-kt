package io.github.hshevin.marki

import kotlin.math.cos
import kotlin.math.sin

/**
 * Local to parent transform. Maps (x, y) to (a*x + c*y + tx, b*x + d*y + ty).
 * [times] composes transforms, so (outer * inner).map(p) applies inner first.
 * Matrices must be invertible, including at the precision of the native drawing backend.
 */
data class Affine(
    val a: Double = 1.0, val b: Double = 0.0, val c: Double = 0.0, val d: Double = 1.0,
    val tx: Double = 0.0, val ty: Double = 0.0,
) {
    init {
        val det = a.toFloat() * d.toFloat() - b.toFloat() * c.toFloat()
        require(det.isFinite() && det != 0f && a * d != b * c &&
            tx.toFloat().isFinite() && ty.toFloat().isFinite()) { "Expected a finite, invertible affine transform" }
    }

    fun map(point: Pt) = Pt(a * point.x + c * point.y + tx, b * point.x + d * point.y + ty)

    operator fun times(inner: Affine) = Affine(
        a * inner.a + c * inner.b, b * inner.a + d * inner.b,
        a * inner.c + c * inner.d, b * inner.c + d * inner.d,
        a * inner.tx + c * inner.ty + tx, b * inner.tx + d * inner.ty + ty,
    )

    fun inverted(): Affine {
        val det = a * d - b * c
        return Affine(d / det, -b / det, -c / det, a / det, (c * ty - d * tx) / det, (b * tx - a * ty) / det)
    }

    companion object {
        fun translation(x: Double, y: Double) = Affine(tx = x, ty = y)
        fun scale(x: Double, y: Double = x) = Affine(a = x, d = y)

        /** Positive radians turn clockwise in a top-left coordinate system. */
        fun rotation(radians: Double): Affine {
            val cos = cos(radians)
            val sin = sin(radians)
            return Affine(cos, sin, -sin, cos)
        }
    }
}

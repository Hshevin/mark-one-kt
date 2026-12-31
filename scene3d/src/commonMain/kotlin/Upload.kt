package io.github.hshevin.marki.scene3d

/** 16 floats per vertex, matching all three native input layouts. */
internal fun Mesh.pack(): FloatArray {
    val data = FloatArray(positions.size / 3 * 16)
    for (i in 0 until positions.size / 3) {
        val offset = i * 16
        for (j in 0..2) {
            data[offset + j] = positions[i * 3 + j]
            data[offset + 3 + j] = normals?.get(i * 3 + j) ?: if (j == 2) 1f else 0f
        }
        for (j in 0..3) {
            data[offset + 6 + j] = tangents?.get(i * 4 + j) ?: 0f
            data[offset + 12 + j] = colors?.get(i * 4 + j) ?: 1f
        }
        for (j in 0..1) data[offset + 10 + j] = uv0?.get(i * 2 + j) ?: 0f
    }
    return data
}

private fun Mesh.center(): FloatArray = FloatArray(3) { axis ->
    var low = positions[axis]
    var high = low
    for (i in axis until positions.size step 3) {
        low = minOf(low, positions[i])
        high = maxOf(high, positions[i])
    }
    low * .5f + high * .5f
}

internal class Draw(val id: Int, part: Part, centers: MutableMap<Mesh, FloatArray>) {
    val blend = part.material.alphaMode == AlphaMode.BLEND
    val cull = !part.material.doubleSided
    val q = FloatArray(52)
    private val center = FloatArray(3)

    init {
        val w = part.world
        w.copyInto(q, 16)
        val det = w[0] * (w[5]*w[10] - w[6]*w[9]) - w[4] * (w[1]*w[10] - w[2]*w[9]) +
            w[8] * (w[1]*w[6] - w[2]*w[5])
        q[35] = if (det < 0) -1f else 1f
        with(part.material) {
            baseColor.copyInto(q, 36)
            emissive.copyInto(q, 40)
            q[43] = normalScale
            q[44] = metallic
            q[45] = roughness
            q[46] = occlusionStrength
            q[47] = alphaCutoff
            q[48] = alphaMode.ordinal.toFloat()
            q[49] = if (unlit) 1f else 0f
            q[50] = if (normalMap != null) 1f else 0f
        }
        if (blend) {
            val local = centers.getOrPut(part.mesh) { part.mesh.center() }
            for (axis in 0..2) {
                for (j in 0..2) center[j] += w[axis * 4 + j] * local[axis]
            }
            for (j in 0..2) center[j] += w[12 + j]
        }
    }

    fun depth(vp: FloatArray) = center[0] * vp[3] + center[1] * vp[7] + center[2] * vp[11]
}

internal fun ground(b: FloatArray): Part {
    val radius = maxOf(b[3] - b[0], b[4] - b[1], b[5] - b[2], .001f)
    val p = FloatArray(42 * 12)
    val indices = IntArray(42 * 6)
    for (i in 0 until 42) {
        val line = (i % 21 - 10) * radius / 5f
        for (j in 0..3) {
            val along = if (j < 2) -2 * radius else 2 * radius
            val across = line + if (j == 1 || j == 2) radius * .002f else 0f
            val k = i * 12 + j * 3
            p[k] = (b[0] + b[3]) / 2 + if (i < 21) along else across
            p[k + 1] = b[1] - .001f * radius
            p[k + 2] = (b[2] + b[5]) / 2 + if (i < 21) across else along
        }
        intArrayOf(0, 1, 2, 0, 2, 3).forEachIndexed { j, v -> indices[i * 6 + j] = i * 4 + v }
    }
    require(p.all { it.isFinite() }) { "Bounds overflow" }
    return Part(Mesh(p, indices), Material(floatArrayOf(.23f,.28f,.33f,1f), doubleSided = true, unlit = true))
}

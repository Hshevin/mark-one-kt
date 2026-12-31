package io.github.hshevin.marki.scene3d

// Mesh, Texture and Material are final classes with reference equality.
internal data class MapUse(val texture: Texture, val srgb: Boolean)
internal data class Slot(val part: Int, val index: Int)

internal class Resources {
    val meshes = mutableMapOf<Mesh, Int>()
    val textures = mutableMapOf<MapUse, Slot>()
    var vertices = 0
    var indices = 0
    var pixels = 0L
    var mipPixels = 0L

    fun mesh(id: Int, m: Mesh) {
        if (m in meshes) return
        val n = m.positions.size / 3
        require(n in 3..4_000_000 - vertices && m.indices.size in 3..12_000_000 - indices) { "Mesh budget at $id" }
        vertices += n
        indices += m.indices.size
        require(m.positions.valid(n * 3) && m.indices.size % 3 == 0 && m.indices.all { it in 0 until n }) {
            "Invalid geometry at $id"
        }
        require(m.normals?.valid(n * 3) != false && m.tangents?.valid(n * 4) != false &&
            m.uv0?.valid(n * 2) != false && m.colors?.valid(n * 4) != false) { "Invalid attributes at $id" }
        meshes[m] = id
    }

    fun texture(id: Int, slot: Int, map: Texture) {
        val use = MapUse(map, slot == 0 || slot == 3)
        if (use in textures) return
        var w = map.width
        var h = map.height
        require(w in 1..8192 && h in 1..8192 && map.rgba.size == w * h * 4) { "Invalid texture at $id" }
        pixels += w * h
        require(pixels <= 67_108_864) { "Texture budget at $id" }
        while (true) {
            mipPixels += w * h
            if (w == 1 && h == 1) break
            w = maxOf(1, w / 2)
            h = maxOf(1, h / 2)
        }
        require(mipPixels <= 100_663_296) { "Mip chain budget at $id" }
        textures[use] = Slot(id, slot)
    }
}

private fun FloatArray.valid(size: Int) = this.size == size && all { it.isFinite() }

internal fun Model.validate(): Resources {
    require(parts.size in 1..4096) { "Expected 1..4096 parts" }
    require(bounds.valid(6) && (0..2).all { bounds[it] <= bounds[it + 3] }) { "Invalid bounds" }
    val resources = Resources()
    val materials = mutableSetOf<Material>()
    for ((id, part) in parts.withIndex()) {
        resources.mesh(id, part.mesh)
        val w = part.world
        require(w.valid(16) && w[3] == 0f && w[7] == 0f && w[11] == 0f && w[15] == 1f) { "Invalid world at $id" }
        if (!materials.add(part.material)) continue
        with(part.material) {
            require(baseColor.valid(4) && baseColor.all { it in 0f..1f } && emissive.valid(3) &&
                emissive.all { it >= 0f } && metallic in 0f..1f && roughness in 0f..1f &&
                normalScale.isFinite() && occlusionStrength in 0f..1f && alphaCutoff.isFinite() &&
                alphaCutoff >= 0f) { "Invalid material at $id" }
            maps.forEachIndexed { slot, map -> if (map != null) resources.texture(id, slot, map) }
        }
    }
    return resources
}

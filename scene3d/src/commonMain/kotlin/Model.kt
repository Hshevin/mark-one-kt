package io.github.hshevin.marki.scene3d

/** 顶点属性按位置顺序紧排，索引为逆时针三角形列表。 */
class Mesh(
    val positions: FloatArray, val indices: IntArray, val normals: FloatArray? = null,
    val tangents: FloatArray? = null, val uv0: FloatArray? = null, val colors: FloatArray? = null,
)

enum class Wrap { REPEAT, CLAMP, MIRROR }
enum class AlphaMode { OPAQUE, MASK, BLEND }

/** 左上为原点，逐行 RGBA8，非预乘。 */
class Texture(
    val width: Int, val height: Int, val rgba: ByteArray,
    val wrapU: Wrap = Wrap.REPEAT, val wrapV: Wrap = Wrap.REPEAT, val linearFilter: Boolean = true,
)

/** 颜色因子为线性值。baseColor 和 emissive 贴图按 sRGB 解码。 */
class Material(
    val baseColor: FloatArray = floatArrayOf(1f, 1f, 1f, 1f), val baseColorMap: Texture? = null,
    val metallic: Float = 1f, val roughness: Float = 1f, val metallicRoughnessMap: Texture? = null,
    val normalMap: Texture? = null, val normalScale: Float = 1f,
    val emissive: FloatArray = FloatArray(3), val emissiveMap: Texture? = null,
    val occlusionMap: Texture? = null, val occlusionStrength: Float = 1f,
    val alphaMode: AlphaMode = AlphaMode.OPAQUE, val alphaCutoff: Float = .5f,
    val doubleSided: Boolean = false, val unlit: Boolean = false,
) {
    internal val maps get() = listOf(baseColorMap, metallicRoughnessMap, normalMap, emissiveMap, occlusionMap)
}

/** world 为列主序仿射矩阵。 */
class Part(
    val mesh: Mesh, val material: Material = Material(),
    val world: FloatArray = FloatArray(16) { if (it % 5 == 0) 1f else 0f },
)

/** 世界空间包围盒依次为 minXYZ、maxXYZ。 */
class Model(val parts: List<Part>, val bounds: FloatArray)

private fun FloatArray.valid(size: Int) = this.size == size && all { it.isFinite() }

internal fun Model.validate() {
    require(parts.size in 1..4096) { "Expected 1..4096 parts" }
    require(bounds.valid(6) && (0..2).all { bounds[it] <= bounds[it + 3] }) { "Invalid bounds" }
    var vertices = 0
    var indices = 0
    var pixels = 0L
    for ((id, part) in parts.withIndex()) {
        val m = part.mesh
        val n = m.positions.size / 3
        require(n in 3..4_000_000 - vertices && m.indices.size in 3..12_000_000 - indices) { "Mesh budget at $id" }
        vertices += n
        indices += m.indices.size
        require(m.positions.valid(n * 3) && m.indices.size % 3 == 0 && m.indices.all { it in 0 until n }) {
            "Invalid geometry at $id"
        }
        require(m.normals?.valid(n * 3) != false && m.tangents?.valid(n * 4) != false &&
            m.uv0?.valid(n * 2) != false && m.colors?.valid(n * 4) != false) { "Invalid attributes at $id" }
        val w = part.world
        require(w.valid(16) && w[3] == 0f && w[7] == 0f && w[11] == 0f && w[15] == 1f) { "Invalid world at $id" }
        with(part.material) {
            require(baseColor.valid(4) && baseColor.all { it in 0f..1f } && emissive.valid(3) &&
                emissive.all { it >= 0f } && metallic in 0f..1f && roughness in 0f..1f &&
                normalScale.isFinite() && occlusionStrength in 0f..1f && alphaCutoff.isFinite() &&
                alphaCutoff >= 0f) { "Invalid material at $id" }
            for (map in maps.filterNotNull()) {
                require(map.width in 1..8192 && map.height in 1..8192 &&
                    map.rgba.size == map.width * map.height * 4) { "Invalid texture at $id" }
                pixels += map.rgba.size / 4
                require(pixels <= 67_108_864) { "Texture budget at $id" }
            }
        }
    }
}

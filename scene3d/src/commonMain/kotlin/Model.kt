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

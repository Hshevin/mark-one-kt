package io.github.hshevin.marki.scene3d

import io.github.hshevin.marki.*
import kotlin.test.*
import kotlin.math.abs

private val bounds = floatArrayOf(-1f,-1f,-1f,1f,1f,1f)
private val camera = Camera()
private val red = Material(floatArrayOf(1f,0f,0f,1f), unlit = true)
private val green = Material(floatArrayOf(0f,1f,0f,1f), unlit = true)

private fun face(material: Material, z: Float = 0f, reverse: Boolean = false): Part {
    val indices = intArrayOf(0,1,2,2,3,0)
    if (reverse) indices.reverse()
    return Part(Mesh(floatArrayOf(-1f,-1f,z, 1f,-1f,z, 1f,1f,z, -1f,1f,z), indices,
        uv0 = floatArrayOf(0f,1f, 1f,1f, 1f,0f, 0f,0f)), material)
}

private fun pixels(vararg parts: Part, check: (RasterImage) -> Unit) {
    Renderer(Model(parts.toList(), bounds)).use { it.render(camera, 100, 100).use(check) }
}

class Pixels {
    @Test fun validation() {
        val p = face(red)
        fun reject(part: Part) = assertFailsWith<IllegalArgumentException> { Model(listOf(part), bounds).validate() }
        reject(face(Material(metallic = Float.NaN)))
        reject(face(Material(baseColorMap = Texture(Int.MAX_VALUE, 2, byteArrayOf()))))
        reject(Part(Mesh(p.mesh.positions, intArrayOf(-1,0,1))))
        reject(Part(Mesh(p.mesh.positions, intArrayOf(0,1,4))))
        reject(Part(Mesh(p.mesh.positions, intArrayOf(0,1))))
        reject(Part(Mesh(p.mesh.positions, p.mesh.indices, normals = floatArrayOf(1f))))
        assertFailsWith<IllegalArgumentException> { Model(List(4097) { p }, bounds).validate() }
        p.mesh.positions[0] = Float.POSITIVE_INFINITY
        reject(p)
    }

    @Test fun projection() {
        val m = Camera(near = 1f, far = 10f).viewProjection(2f)
        fun depth(z: Float) = (m[10]*z + m[14]) / (m[11]*z + m[15])
        assertEquals(0f, depth(3f), .00001f)
        assertEquals(1f, depth(-6f), .00001f)
        assertEquals(m[5], 2*m[0])
        assertFailsWith<IllegalArgumentException> { Camera(distance = Float.NaN).viewProjection(1f) }
        assertFailsWith<IllegalArgumentException> { Camera(near = 2f, far = 1f).viewProjection(1f) }
    }

    @Test fun cubeDepthResizeRecreate() {
        val sides = Mesh(face(red,1f).mesh.positions + face(red,-1f).mesh.positions,
            intArrayOf(0,4,5,5,1,0, 2,6,7,7,3,2, 1,5,6,6,2,1, 3,7,4,4,0,3))
        val cube = Model(listOf(face(red,1f), Part(sides, green), face(green,-1f,true), face(green)), bounds)
        repeat(2) {
            val r = Renderer(cube)
            r.use {
                assertTrue(r.samples in listOf(1,4))
                r.render(camera, 100, 100).use {
                    assertEquals(Rgba(255,0,0), it.pixel(50,50))
                    assertEquals(0, it.pixel(0,0).a)
                }
                r.render(camera.copy(yaw = 1.57f), 201, 99).use {
                    assertEquals(Rgba(0,255,0), it.pixel(100,49))
                }
            }
            r.close()
            assertFailsWith<IllegalStateException> { r.render(camera, 1, 1) }
        }
    }

    @Test fun culling() {
        pixels(face(red, reverse = true)) { assertEquals(0, it.pixel(50,50).a) }
        pixels(face(Material(unlit = true, doubleSided = true), reverse = true)) {
            assertEquals(255, it.pixel(50,50).a)
        }
    }

    @Test fun textureAndSrgb() {
        val tex = Texture(1, 2, byteArrayOf(-128,0,0,-1, 0,0,-1,-1), linearFilter = false)
        pixels(face(Material(baseColorMap = tex, unlit = true))) {
            assertTrue(abs(it.pixel(50,30).r - 128) <= 1)
            assertEquals(Rgba(0,0,255), it.pixel(50,70))
        }
        pixels(face(Material(floatArrayOf(.5f,0f,0f,1f), unlit = true))) {
            assertTrue(abs(it.pixel(50,50).r - 188) <= 1)
        }
    }

    @Test fun transparency() {
        fun layer(mode: AlphaMode) = face(Material(floatArrayOf(1f,0f,0f,.5f),
            unlit = true, alphaMode = mode, alphaCutoff = .6f), 1f)
        pixels(layer(AlphaMode.MASK), face(green)) { assertEquals(Rgba(0,255,0), it.pixel(50,50)) }
        pixels(layer(AlphaMode.BLEND), face(green)) {
            val p = it.pixel(50,50)
            assertTrue(p.r in 127..128 && p.g in 127..128 && p.a == 255, "$p")
        }
        pixels(layer(AlphaMode.BLEND)) { assertTrue(it.pixel(50,50).a in 127..128) }
    }
}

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
    testRenderer(Model(parts.toList(), bounds)).use { it.render(camera, 100, 100).use(check) }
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
            val r = testRenderer(cube)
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

    @Test fun wireframeBackgroundAndInvalidSize() {
        testRenderer(Model(listOf(face(red)), bounds)).use { r ->
            assertFailsWith<IllegalArgumentException> { r.render(camera, Int.MAX_VALUE, 1) }
            assertFailsWith<IllegalArgumentException> { r.render(camera, 8192, 8192) }
            val background = Rgba(0,255,0,128)
            r.render(camera, 100, 100, background, wireframe = true).use {
                assertEquals(background, it.pixel(35,40))
                assertTrue(it.copyRgba().filterIndexed { i, _ -> i % 4 == 0 }.any { v -> v != 0.toByte() })
            }
        }
    }

    @Test fun lightingAndTextureChannels() {
        fun tex(r: Int, g: Int, b: Int) = Texture(1,1,byteArrayOf(r.toByte(),g.toByte(),b.toByte(),-1))
        val black = floatArrayOf(0f,0f,0f,1f)
        val lit = Material(black, metallicRoughnessMap = tex(0,128,255), normalMap = tex(128,128,255),
            emissive = floatArrayOf(1f,1f,1f), emissiveMap = tex(128,0,0), occlusionMap = tex(0,0,0))
        pixels(face(lit)) {
            val p = it.pixel(50,50)
            assertTrue(p.r in 150..160 && p.g < 3 && p.b < 3, "$p")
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

class Sharing {
    @Test fun atlasAndMesh() {
        val atlas = Texture(4096,4096,ByteArray(4096*4096*4).apply { fill(-1) })
        val source = face(red).mesh
        val mesh = Mesh(source.positions.copyOf(21_000 * 3), source.indices)
        val model = Model(List(200) {
            Part(mesh, Material(floatArrayOf(1f,0f,0f,1f), baseColorMap = atlas, unlit = true))
        }, bounds)
        val plan = model.validate()
        assertEquals(21_000, plan.vertices)
        assertEquals(6, plan.indices)
        assertEquals(1, plan.meshes.size)
        assertEquals(1, plan.textures.size)
        assertEquals(16_777_216L, plan.pixels)
        assertEquals(22_369_621L, plan.mipPixels)
        repeat(2) {
            testRenderer(model).use { r ->
                r.render(camera, 32, 32).use { assertEquals(Rgba(255,0,0), it.pixel(16,16)) }
            }
        }
    }

    @Test fun textureIdentityAndColorSpace() {
        val bytes = byteArrayOf(-128,-128,-128,-1)
        val tex = Texture(1,1,bytes)
        val material = Material(baseColorMap = tex, emissiveMap = tex, occlusionMap = tex, metallicRoughnessMap = tex)
        val model = Model(listOf(face(material), face(Material(baseColorMap = Texture(1,1,bytes)))), bounds)
        val plan = model.validate()
        assertEquals(3, plan.textures.size)
        assertEquals(3L, plan.pixels)
        assertEquals(Slot(0,0), plan.textures[MapUse(tex,true)])
        assertEquals(Slot(0,1), plan.textures[MapUse(tex,false)])
        pixels(face(material)) { assertEquals(255, it.pixel(50,50).a) }
    }
}

class Mipmaps {
    @Test fun minifiedSrgbChecker() {
        val size = 512
        val bytes = ByteArray(size * size * 4) { i ->
            if (i % 4 == 3 || ((i / 4 + i / 4 / size) and 1) == 0) -1 else 0
        }
        for (linear in listOf(true, false)) {
            val map = Texture(size, size, bytes, linearFilter = linear)
            pixels(face(Material(baseColorMap = map, unlit = true))) { image ->
                for (y in 24..75) for (x in 24..75) {
                    val p = image.pixel(x,y)
                    assertTrue(p.r in 185..191 && p.r == p.g && p.r == p.b && p.a == 255,
                        "linear=$linear ($x,$y) expected sRGB(0.5) at minification, got $p")
                }
            }
        }
    }
}

class Recovery {
    @Test fun injectedFailures() {
        val model = Model(listOf(face(red)), bounds)
        for ((fault, message) in listOf(Renderer.Fault.ALLOCATION to "out of memory",
            Renderer.Fault.DEVICE_LOST to "device lost")) {
            val renderer = testRenderer(model)
            renderer.render(camera, 32, 32).use { assertEquals(255, it.pixel(16,16).r) }
            renderer.fault = fault
            val error = assertFailsWith<IllegalStateException> { renderer.render(camera, 64, 64) }
            assertContains(error.message.orEmpty(), message)
            val closed = assertFailsWith<IllegalStateException> { renderer.render(camera, 32, 32) }
            assertContains(closed.message.orEmpty(), "closed")
            renderer.close()
            testRenderer(model).use { fresh ->
                fresh.render(camera, 64, 64).use { assertEquals(Rgba(255,0,0), it.pixel(32,32)) }
            }
        }
    }
}

@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki.scene3d

import kotlinx.cinterop.toKString
import kotlin.test.*
import kotlin.time.measureTime
import platform.posix.getenv

internal fun testRenderer(model: Model, profile: Boolean = false): Renderer {
    val vendor = when (getenv("MARKI_TEST_GPU")?.toKString()) {
        "intel" -> 0x8086
        "nvidia" -> 0x10de
        else -> if (profile) 0 else null
    }
    return Renderer(model, vendor)
}

class Benchmark {
    // One tiled, indexed patch. Every instance covers a different part of the frame.
    private fun tiled(nx: Int, ny: Int): Model {
        val positions = FloatArray((nx + 1) * (ny + 1) * 3)
        val normals = FloatArray(positions.size)
        val uv = FloatArray((nx + 1) * (ny + 1) * 2)
        for (y in 0..ny) for (x in 0..nx) {
            val i = y * (nx + 1) + x
            positions[i * 3] = .25f * x / nx
            positions[i * 3 + 1] = .30f * y / ny
            normals[i * 3 + 2] = 1f
            uv[i * 2] = x.toFloat() / nx
            uv[i * 2 + 1] = y.toFloat() / ny
        }
        val offsets = intArrayOf(0,1,nx+2,nx+2,nx+1,0)
        val indices = IntArray(nx * ny * 6) { it / 6 + it / (nx * 6) + offsets[it % 6] }
        val mesh = Mesh(positions, indices, normals, uv0 = uv)
        val bytes = ByteArray(1024 * 1024 * 4) { i ->
            if (i % 4 == 3 || (i / 64 + i / 65536) % 2 == 0) -1 else 96
        }
        val atlas = Texture(1024, 1024, bytes)
        val materials = List(16) { i ->
            Material(floatArrayOf(.8f,.25f + i * .04f,.15f,1f), baseColorMap = atlas,
                metallic = i / 16f, roughness = .25f + i * .04f, metallicRoughnessMap = atlas)
        }
        val parts = List(200) { i ->
            Part(mesh, materials[i % 16]).also {
                it.world[12] = (i % 20 - 10) * .25f
                it.world[13] = (i / 20 - 5) * .30f
            }
        }
        return Model(parts, floatArrayOf(-2.5f,-1.5f,0f,2.5f,1.5f,0f))
    }

    @Test fun frames() {
        for ((nx,ny) in listOf(25 to 10, 50 to 50)) testRenderer(tiled(nx,ny), profile = true).use { r ->
            for ((w,h) in listOf(1920 to 1080, 2560 to 1600)) {
                val rows = List(26) { i ->
                    val elapsed = measureTime {
                        r.render(Camera(yaw = i * .003f), w, h).use {
                            assertEquals(255, it.pixel(w/2,h/2).a)
                        }
                    }
                    listOf(r.timing[0], r.timing[1], elapsed.inWholeNanoseconds / 1e6)
                }.drop(5).filter { it[0] >= 0 }
                assertTrue(rows.size >= 11, "Too few valid timestamps on ${r.adapter}: ${rows.size}")
                val median = (0..2).map { col -> rows.map { it[col] }.sorted()[rows.size/2] }
                println("${r.adapter} ${nx*ny*400} ${w}x$h samples=${r.samples} n=${rows.size} gpu/read/total ms $median")
            }
        }
    }
}

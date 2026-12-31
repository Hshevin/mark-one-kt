package io.github.hshevin.marki.scene3d

import kotlin.test.*
import kotlin.time.measureTime

class Benchmark {
    private fun plane(nx: Int, ny: Int): Model {
        val positions = FloatArray((nx + 1) * (ny + 1) * 3)
        val normals = FloatArray(positions.size)
        for (y in 0..ny) for (x in 0..nx) {
            val k = (y * (nx + 1) + x) * 3
            positions[k] = 5f * x / nx - 2.5f
            positions[k + 1] = 3f * y / ny - 1.5f
            normals[k + 2] = 1f
        }
        val offsets = intArrayOf(0,1,nx+2,nx+2,nx+1,0)
        val indices = IntArray(nx * ny * 6) { it / 6 + it / (nx * 6) + offsets[it % 6] }
        return Model(listOf(Part(Mesh(positions, indices, normals), Material(metallic = .2f))),
            floatArrayOf(-2.5f,-1.5f,0f,2.5f,1.5f,0f))
    }

    @Test fun frames() {
        for ((nx,ny) in listOf(250 to 200, 1000 to 500)) Renderer(plane(nx,ny)).use { r ->
            for ((w,h) in listOf(1920 to 1080, 2560 to 1600)) {
                val rows = List(26) { i ->
                    val elapsed = measureTime {
                        r.render(Camera(yaw = i * .003f), w, h).use {
                            assertEquals(255, it.pixel(w/2,h/2).a)
                        }
                    }
                    listOf(r.timing[0], r.timing[1], elapsed.inWholeNanoseconds / 1e6)
                }.drop(5)
                val median = (0..2).map { col -> rows.map { it[col] }.sorted()[10] }
                println("${nx*ny*2} ${w}x$h samples=${r.samples} gpu/read/total ms $median")
            }
        }
    }
}

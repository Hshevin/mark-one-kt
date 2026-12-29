package drawing

import io.github.hshevin.marki.*
import kotlin.random.Random

// A self-contained source image. This runs once, before the first window paint.
internal fun lake(): RasterImage = offscreen(1440, 880, 2.0) { c ->
    val cream = Rgba(255, 247, 195)
    val ink = Rgba(20, 55, 62)
    val random = Random(17)

    fun gradient(top: Int, end: Int, a: Rgba, b: Rgba) {
        val box = Rect(0.0, top.toDouble(), 720.0, (end - top).toDouble())
        c.fill(box, LinearGradient(box.topLeft, Pt(0.0, box.bottom), a, b))
    }
    fun polygon(color: Rgba, vararg points: Int) {
        c.fill(VectorPath {
            moveTo(Pt(points[0].toDouble(), points[1].toDouble()))
            for (i in 2 until points.size step 2) lineTo(Pt(points[i].toDouble(), points[i + 1].toDouble()))
            close()
        }, color)
    }

    gradient(0, 250, Rgba(236, 142, 107), Rgba(255, 224, 149))
    c.fill(Rect(0.0, 0.0, 720.0, 250.0),
        RadialGradient(Pt(498.0, 142.0), 165.0, cream.withAlpha(165), cream.withAlpha(0)))
    c.circle(Pt(498.0, 142.0), 57.0, cream)
    for (y in listOf(96, 111, 118, 148, 155, 162, 171)) {
        val x = random.nextInt(385, 514).toDouble()
        c.fill(Rect(x, y.toDouble(), random.nextDouble(45.0, 144.0), 2.5), Rgba(255, 197, 133, 160))
    }
    polygon(Rgba(210, 117, 93), 0,250, 0,104, 98,127, 176,91, 227,128, 278,140, 326,167,
        370,151, 418,177, 475,192, 546,170, 601,132, 650,147, 720,112, 720,250)
    polygon(Rgba(132, 94, 96), 0,250, 0,122, 52,149, 110,168, 200,152, 248,171, 282,178,
        327,201, 390,218, 488,204, 550,193, 630,167, 720,174, 720,250)
    polygon(Rgba(66, 92, 98), 0,250, 0,152, 72,174, 116,196, 201,214, 251,211, 321,233,
        370,239, 440,224, 517,216, 643,179, 720,149, 720,250)

    gradient(250, 440, Rgba(137, 181, 167), Rgba(38, 99, 110))
    for (i in 0..280) {
        val y = random.nextDouble(251.0, 434.0)
        val x = random.nextDouble(0.0, 720.0)
        c.fill(Rect(x, y, random.nextDouble(4.0, 52.0), 1.0), if (i % 3 == 0) ink.withAlpha(36) else cream.withAlpha(52))
    }
    repeat(52) {
        val y = random.nextDouble(250.0, 380.0)
        val w = random.nextDouble(7.0, 64.0)
        c.fill(Rect(498.0 + random.nextDouble(-30.0, 30.0) - w / 2, y, w, 1.8), cream.withAlpha(190))
    }

    fun shore(color: Rgba, extent: Int, shore: Double, slope: Double) {
        c.fill(VectorPath {
            for (x in 0..extent step 3) {
                val bottom = shore - (extent - x) * slope
                val h = random.nextDouble(6.0, 26.0)
                moveTo(Pt(x - 5.0, bottom + 5))
                lineTo(Pt(x.toDouble(), bottom - h))
                lineTo(Pt(x + 5.0, bottom + 5))
                close()
            }
            moveTo(Pt(0.0, shore - extent * slope))
            lineTo(Pt(extent.toDouble(), shore))
            lineTo(Pt(0.0, shore + 12))
            close()
        }, color)
    }
    shore(Rgba(34, 72, 79), 267, 262.0, 0.24)
    c.transformed(Affine.translation(720.0, 0.0) * Affine.scale(-1.0, 1.0)) {
        shore(ink, 164, 276.0, 0.39)
    }
    // The boat and the birds also give the loupe something small to inspect.
    polygon(ink.withAlpha(120), 272,333, 342,333, 288,338)
    polygon(ink, 273,320, 344,320, 334,331, 282,331)
    c.fill(Rect(312.0, 254.0, 2.0, 68.0), ink)
    polygon(cream, 311,258, 311,315, 277,315)
    polygon(Rgba(226, 82, 54), 317,273, 340,315, 317,315)
    val bird = VectorPath {
        moveTo(Pt(-9.0, -3.0))
        quadTo(Pt(-3.0, -4.0), Pt.ZERO)
        quadTo(Pt(2.0, -5.0), Pt(9.0, -6.0))
    }
    for ((x, y) in listOf(308 to 81, 333 to 68, 345 to 91, 376 to 75)) {
        c.transformed(Affine.translation(x.toDouble(), y.toDouble())) { c.stroke(bird, ink, 1.8) }
    }
}

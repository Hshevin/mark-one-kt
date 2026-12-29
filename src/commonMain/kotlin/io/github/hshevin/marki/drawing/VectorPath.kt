package io.github.hshevin.marki

enum class FillRule { NON_ZERO, EVEN_ODD }

/**
 * Immutable geometry in logical units. Begin each subpath with [Builder.moveTo].
 * Fills and clips implicitly close open subpaths. Strokes close only on [Builder.close].
 */
class VectorPath(val fillRule: FillRule = FillRule.NON_ZERO, build: Builder.() -> Unit) {
    // One packed buffer per path. Native bridges borrow it for one operation.
    internal val commands = Builder().apply(build).snapshot()
    val isEmpty get() = commands.isEmpty()

    /** A custom canvas can consume the path without retaining a native handle. */
    interface Sink {
        fun moveTo(point: Pt)
        fun lineTo(point: Pt)
        fun cubicTo(first: Pt, second: Pt, end: Pt)
        fun close()
    }

    class Builder internal constructor() : Sink {
        private var buffer = DoubleArray(32)
        private var size = 0
        private var current: Pt? = null

        private fun add(value: Double) {
            if (size == buffer.size) buffer = buffer.copyOf(size * 2)
            buffer[size++] = value
        }

        private fun Pt.validate() {
            require(x.toFloat().isFinite() && y.toFloat().isFinite()) { "Non-finite path coordinate" }
        }

        private fun add(p: Pt) {
            add(p.x)
            add(p.y)
        }

        private fun start() = requireNotNull(current) { "Begin a subpath with moveTo" }

        override fun moveTo(point: Pt) {
            point.validate()
            add(MOVE)
            add(point)
            current = point
        }

        override fun lineTo(point: Pt) {
            start()
            point.validate()
            add(LINE)
            add(point)
            current = point
        }

        /** An exact degree elevation lets all backends replay the same cubic. */
        fun quadTo(control: Pt, end: Pt) {
            val from = start()
            cubicTo(from + (control - from) * (2.0 / 3), end + (control - end) * (2.0 / 3), end)
        }

        override fun cubicTo(first: Pt, second: Pt, end: Pt) {
            start()
            first.validate()
            second.validate()
            end.validate()
            add(CUBIC)
            add(first)
            add(second)
            add(end)
            current = end
        }

        override fun close() {
            start()
            add(CLOSE)
            current = null
        }

        internal fun snapshot() = buffer.copyOf(size)
    }

    /** A conservative paint extent. The actual path and its fill rule still define the clip. */
    internal fun controlBounds(): Rect {
        var left = Double.POSITIVE_INFINITY
        var top = Double.POSITIVE_INFINITY
        var right = Double.NEGATIVE_INFINITY
        var bottom = Double.NEGATIVE_INFINITY
        var i = 0
        while (i < commands.size) {
            val op = commands[i++]
            if (op == CLOSE) continue
            repeat(if (op == CUBIC) 3 else 1) {
                val x = commands[i++]
                val y = commands[i++]
                left = minOf(left, x)
                top = minOf(top, y)
                right = maxOf(right, x)
                bottom = maxOf(bottom, y)
            }
        }
        return Rect(left, top, right - left, bottom - top)
    }

    fun replay(sink: Sink) {
        var i = 0
        fun point() = Pt(commands[i++], commands[i++])
        while (i < commands.size) {
            when (commands[i++]) {
                MOVE -> sink.moveTo(point())
                LINE -> sink.lineTo(point())
                CUBIC -> sink.cubicTo(point(), point(), point())
                CLOSE -> sink.close()
            }
        }
    }

    // Also consumed by the Cairo and Direct2D bridges.
    private companion object {
        const val MOVE = 0.0
        const val LINE = 1.0
        const val CUBIC = 2.0
        const val CLOSE = 3.0
    }
}

package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.math.pow
import kotlin.math.roundToInt

/** All dimensions are logical. The host alone converts them to device pixels. */
enum class Density { COMPACT, COMFORTABLE }
enum class Weight { REGULAR, BOLD }

data class TextStyle(
    val size: Double, val lineHeight: Double, val weight: Weight = Weight.REGULAR, val italic: Boolean = false,
) {
    // Keep both original three-parameter KLIB symbols and their defaults for existing consumers.
    constructor(size: Double, lineHeight: Double, weight: Weight = Weight.REGULAR) :
        this(size, lineHeight, weight, false)

    fun copy(size: Double = this.size, lineHeight: Double = this.lineHeight, weight: Weight = this.weight) =
        TextStyle(size, lineHeight, weight, italic)

    init {
        require(size.isFinite() && size > 0 && lineHeight.isFinite() && lineHeight >= size)
    }

    val strong get() = weight == Weight.BOLD
}

data class Typography(
    val title: TextStyle = TextStyle(22.0, 30.0, Weight.BOLD),
    val heading: TextStyle = TextStyle(16.0, 24.0, Weight.BOLD),
    val body: TextStyle = TextStyle(14.0, 22.0),
    val label: TextStyle = TextStyle(13.0, 20.0, Weight.BOLD),
    val caption: TextStyle = TextStyle(12.0, 18.0),
)

enum class Space { NONE, XS, SM, MD, LG, XL }

data class Spacing(
    val xs: Double = 4.0, val sm: Double = 8.0, val md: Double = 12.0,
    val lg: Double = 20.0, val xl: Double = 28.0,
) {
    init { require(listOf(xs, sm, md, lg, xl).all { it.isFinite() && it >= 0 }) }

    operator fun get(step: Space) = when (step) {
        Space.NONE -> 0.0
        Space.XS -> xs
        Space.SM -> sm
        Space.MD -> md
        Space.LG -> lg
        Space.XL -> xl
    }
}

data class Sizes(
    val control: Double = 36.0, val row: Double = 42.0, val field: Double = 224.0,
    val minField: Double = 116.0, val track: Double = 36.0, val thumb: Double = 16.0,
) {
    init {
        require(listOf(control, row, field, minField, track, thumb).all { it.isFinite() && it > 0 })
        require(minField <= field && thumb + 4 <= track && thumb + 4 <= control)
    }
}

data class Shape(
    val corner: Double = 8.0, val panel: Double = 14.0,
    val border: Double = 1.0, val focus: Double = 2.0,
) {
    init { require(listOf(corner, panel, border, focus).all { it.isFinite() && it >= 0 }) }
}

data class IconStyle(val size: Double = 18.0, val stroke: Double = 1.7) {
    init { require(size.isFinite() && size > 0 && stroke.isFinite() && stroke > 0) }
}

data class Motion(val hoverMs: Int = 100, val toggleMs: Int = 160, val reduced: Boolean = false) {
    init { require(hoverMs >= 0 && toggleMs >= 0) }
}

/** Semantic colors. Text on accent is separate from accent text on a surface. */
data class Scheme(
    val background: Rgba, override val surface: Rgba, override val text: Rgba, override val muted: Rgba, override val disabled: Rgba,
    override val divider: Rgba, override val outline: Rgba, override val hover: Rgba, override val pressed: Rgba, val selected: Rgba,
    override val accent: Rgba, override val onAccent: Rgba, override val danger: Rgba, val onDanger: Rgba, val focus: Rgba,
    val success: Rgba = if (contrastRatio(surface, rgb(0xffffff)) < 3) rgb(0x116742) else rgb(0x72dfae),
    val warning: Rgba = if (contrastRatio(surface, rgb(0xffffff)) < 3) rgb(0x865000) else rgb(0xffca76),
) : SceneStyle {
    fun branded(color: Rgba, foreground: Rgba = readableInk(color)): Scheme {
        require(color.a == 255) { "Use an opaque accent" }
        return copy(accent = color, onAccent = foreground, selected = surface.mix(color, 0.14),
            focus = if (contrastRatio(color, surface) >= 3.0) color else text)
    }

    companion object {
        val light = Scheme(
            rgb(0xf4f6f9), rgb(0xffffff), rgb(0x192333), rgb(0x526175), rgb(0x687282),
            rgb(0xdde3eb), rgb(0x8995a6), rgb(0xeaf0f7), rgb(0xdce5f0), rgb(0xe0ecff),
            rgb(0x235cc7), rgb(0xffffff), rgb(0xb22639), rgb(0xffffff), rgb(0x235cc7),
        )
        val dark = Scheme(
            rgb(0x13171e), rgb(0x1e2530), rgb(0xeff4fb), rgb(0xb5c1d2), rgb(0x99a6ba),
            rgb(0x354151), rgb(0x75849b), rgb(0x2a3647), rgb(0x364559), rgb(0x2b4265),
            rgb(0x95baff), rgb(0x0c2042), rgb(0xff9da9), rgb(0x42131c), rgb(0x95baff),
        )
    }
}

/** A resolved value, safe to copy at a component boundary. No global theme or font registry. */
data class Theme(
    val dark: Boolean,
    val palette: Scheme = if (dark) Scheme.dark else Scheme.light,
    val type: Typography = Typography(),
    val space: Spacing = Spacing(),
    val sizes: Sizes = Sizes(),
    val shape: Shape = Shape(),
    val icons: IconStyle = IconStyle(),
    val motion: Motion = Motion(),
) {
    /** Replace just spacing and control dimensions with a preset. */
    fun withDensity(density: Density) = when (density) {
        Density.COMFORTABLE -> copy(space = Spacing(), sizes = Sizes())
        Density.COMPACT -> copy(space = Spacing(3.0, 6.0, 9.0, 14.0, 20.0),
            sizes = Sizes(30.0, 34.0, 190.0, 100.0, 32.0, 14.0))
    }

    fun branded(color: Rgba) = copy(palette = palette.branded(color))
}

/** One resolver per application or window. Window.appearance selects system, light or dark. */
class DesignSystem(val theme: (dark: Boolean) -> Theme = { if (it) night else day }) {
    private companion object {
        val day = Theme(false)
        val night = Theme(true)
    }

    fun options(
        id: String, title: String, width: Int = 840, height: Int = 600,
        minWidth: Int = minOf(320, width), minHeight: Int = minOf(240, height),
    ) = WindowOptions(id, title, width, height, minWidth, minHeight) { theme(it).palette }
}

enum class ButtonStyle { PRIMARY, SECONDARY, QUIET, DANGER }

data class ControlState(
    val enabled: Boolean = true, val hovered: Boolean = false, val pressed: Boolean = false,
    val selected: Boolean = false, val focused: Boolean = false,
)

data class ControlPaint(val fill: Rgba?, val ink: Rgba, val border: Rgba?, val focus: Rgba?)

/** Resolve interaction and intent together so that a hover never revives a disabled button. */
fun Scheme.button(style: ButtonStyle, state: ControlState): ControlPaint {
    if (!state.enabled) return ControlPaint(if (style == ButtonStyle.QUIET) null else hover, disabled, null, null)
    val focusInk = focus.takeIf { state.focused }
    val emphasis = style == ButtonStyle.PRIMARY || style == ButtonStyle.DANGER
    if (emphasis) {
        val base = if (style == ButtonStyle.DANGER) danger else accent
        val ink = if (style == ButtonStyle.DANGER) onDanger else onAccent
        val amount = when {
            state.pressed -> 0.19
            state.hovered -> 0.09
            state.selected -> 0.12
            else -> 0.0
        }
        val shade = if (ink.luminance() > 0.5) rgb(0) else rgb(0xffffff)
        return ControlPaint(base.mix(shade, amount), ink, ink.takeIf { state.selected }, ink.takeIf { state.focused })
    }
    val fill = when {
        state.pressed -> pressed
        state.selected && state.hovered -> selected.mix(pressed, 0.5)
        state.selected -> selected
        state.hovered -> hover
        style == ButtonStyle.SECONDARY -> surface
        else -> null
    }
    val stroke = when {
        state.selected -> focus
        style == ButtonStyle.SECONDARY -> outline
        else -> null
    }
    return ControlPaint(fill, text, stroke, focusInk)
}

private fun rgb(value: Int) = Rgba.fromArgb(value or 0xff000000.toInt())

internal fun Rgba.mix(to: Rgba, fraction: Double): Rgba {
    val t = fraction.coerceIn(0.0, 1.0)
    fun blend(a: Int, b: Int) = (a + (b - a) * t).roundToInt()
    return Rgba(blend(r, to.r), blend(g, to.g), blend(b, to.b), blend(a, to.a))
}

/** Relative luminance in linear sRGB, after compositing the foreground over the background. */
fun contrastRatio(foreground: Rgba, background: Rgba): Double {
    fun channel(c: Int): Double {
        val v = c / 255.0
        return if (v <= 0.04045) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
    }
    fun luminance(c: Rgba) = 0.2126 * channel(c.r) + 0.7152 * channel(c.g) + 0.0722 * channel(c.b)
    val a = luminance(background.mix(foreground, foreground.a / 255.0))
    val b = luminance(background)
    return (maxOf(a, b) + 0.05) / (minOf(a, b) + 0.05)
}

private fun readableInk(background: Rgba): Rgba {
    val white = rgb(0xffffff)
    val black = rgb(0x000000)
    return if (contrastRatio(white, background) > contrastRatio(black, background)) white else black
}

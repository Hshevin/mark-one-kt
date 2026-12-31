package io.github.hshevin.marki

/** Immutable colors for native fields, scroll bars, menus, hints and focus rings.
 * A custom host can supply just its surface, text and accent. */
interface SceneStyle {
    val surface: Rgba
    val text: Rgba
    val accent: Rgba
    val muted: Rgba
    val disabled: Rgba
    val divider: Rgba
    val outline: Rgba
    val hover: Rgba
    val pressed: Rgba
    val onAccent: Rgba
    val danger: Rgba

    companion object {
        val light: SceneStyle = SceneStyle()
        val dark: SceneStyle = SceneStyle(Rgba(30, 37, 48), Rgba(239, 244, 251), Rgba(149, 186, 255))

        operator fun invoke(
            surface: Rgba = Rgba(255, 255, 255), text: Rgba = Rgba(25, 35, 51), accent: Rgba = Rgba(35, 92, 199),
        ): SceneStyle = HostStyle(surface, text, accent)
    }
}

private class HostStyle(
    override val surface: Rgba, override val text: Rgba, override val accent: Rgba,
) : SceneStyle {
    private fun tint(percent: Int): Rgba {
        fun channel(a: Int, b: Int) = (a * (100 - percent) + b * percent + 50) / 100
        return Rgba(channel(surface.r, text.r), channel(surface.g, text.g), channel(surface.b, text.b))
    }

    override val muted = tint(75)
    override val disabled = tint(55)
    override val divider = tint(15)
    override val outline = tint(48)
    override val hover = tint(8)
    override val pressed = tint(16)
    override val onAccent = if (accent.luminance() > .55) Rgba(0, 0, 0) else Rgba(255, 255, 255)
    override val danger = if (surface.luminance() < .5) Rgba(255, 157, 169) else Rgba(178, 38, 57)
}

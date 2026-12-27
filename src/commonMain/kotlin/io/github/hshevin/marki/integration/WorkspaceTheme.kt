package io.github.hshevin.marki.integration

import io.github.hshevin.marki.Rgba
import io.github.hshevin.marki.WorkspaceStyle
import io.github.hshevin.marki.design.Theme

/**
 * Use this theme's control height and accent for the workspace tab strip.
 * Pass a null [accent] to follow the current window's colors on every frame.
 * This only supplies appearance. The application chooses docking separately.
 */
fun Theme.workspaceStyle(accent: Rgba? = palette.accent): WorkspaceStyle =
    WorkspaceStyle(sizes.control.coerceIn(WorkspaceStyle.headerRange), accent)

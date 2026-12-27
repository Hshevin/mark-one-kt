#pragma once

#include <gtk/gtk.h>

// A drawing area's foreground can turn grey under :backdrop when focus moves
// to a dialog or another window. Prefer the theme's named, state-independent colors.
static inline gboolean marki_system_dark(GtkWidget *window) {
    GtkStyleContext *style = gtk_widget_get_style_context(window);
    GdkRGBA color;
    if (gtk_style_context_lookup_color(style, "theme_bg_color", &color) && color.alpha > 0)
        return color.red + color.green + color.blue < 1.5;
    if (!gtk_style_context_lookup_color(style, "theme_fg_color", &color))
        gtk_style_context_get_color(style, GTK_STATE_FLAG_NORMAL, &color);
    return color.red + color.green + color.blue > 1.5;
}

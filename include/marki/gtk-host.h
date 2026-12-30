#pragma once

#include <gtk/gtk.h>
#include <math.h>

// GTK 3 UI thread only. The host must own a live drawing area, be outside
// painting, and have completed a normal draw since the most recent map.
// Request a fresh draw of this canvas without dispatching queued input.
// The host's completed Surface.frame, not this call, confirms fresh targets.
static inline void marki_gtk_refresh_canvas(GtkWidget *canvas) {
    if (!canvas || !GTK_IS_DRAWING_AREA(canvas) || gtk_widget_in_destruction(canvas) ||
        !gtk_widget_is_drawable(canvas) || !gtk_widget_get_has_window(canvas)) return;
    GdkWindow *window = gtk_widget_get_window(canvas);
    if (!window || gdk_window_is_destroyed(window) || !gdk_window_is_viewable(window)) return;

    // A draw can call back into another translation unit or detach the owner.
    // Keep only the GdkWindow alive and never touch the widget after dispatch.
    const char *busy = "io.github.hshevin.marki.refresh-canvas";
    if (g_object_get_data(G_OBJECT(window), busy)) return;
    g_object_ref(window);
    g_object_set_data(G_OBJECT(window), busy, GINT_TO_POINTER(1));
    gtk_widget_queue_draw(canvas);
    // GTK 3 has no direct non-deprecated equivalent for a synchronous expose.
    G_GNUC_BEGIN_IGNORE_DEPRECATIONS
    gdk_window_process_updates(window, FALSE);
    G_GNUC_END_IGNORE_DEPRECATIONS
    g_object_set_data(G_OBJECT(window), busy, NULL);
    g_object_unref(window);
}

// For presses and releases. Returns NULL for an unmapped key, a string literal
// for a special key, or the caller's buffer for a printable ASCII key.
static inline const char *marki_gtk_key_name(guint keyval, char ascii[2]) {
    guint symbol = gdk_keyval_to_lower(keyval);
    switch (symbol) {
        case GDK_KEY_Return: case GDK_KEY_KP_Enter: return "enter";
        case GDK_KEY_Tab: case GDK_KEY_ISO_Left_Tab: return "tab";
        case GDK_KEY_BackSpace: case GDK_KEY_Delete: return "delete";
        case GDK_KEY_Escape: return "escape";
        case GDK_KEY_space: return "space";
        case GDK_KEY_Page_Up: return "pageUp";
        case GDK_KEY_Page_Down: return "pageDown";
        case GDK_KEY_Left: return "left";
        case GDK_KEY_Right: return "right";
        case GDK_KEY_Up: return "up";
        case GDK_KEY_Down: return "down";
        case GDK_KEY_Home: return "home";
        case GDK_KEY_End: return "end";
        case GDK_KEY_KP_Add: case GDK_KEY_equal: return "+";
        case GDK_KEY_KP_Subtract: return "-";
        case GDK_KEY_F1: return "f1";
        case GDK_KEY_F2: return "f2";
        case GDK_KEY_F6: return "f6";
        case GDK_KEY_F3: return "f3";
        case GDK_KEY_F9: return "f9";
        case GDK_KEY_F11: return "f11";
        default:
            if (symbol < 33 || symbol > 126) return NULL;
            ascii[0] = (char)symbol;
            ascii[1] = 0;
            return ascii;
    }
}

typedef struct {
    guint32 time;
    double x, y;
} KitGtkClick;

// Keep one zero-initialized KitGtkClick per view. Pass only GDK_BUTTON_PRESS:
// GTK emits an additional GDK_2BUTTON_PRESS for the same second press.
static inline gboolean marki_gtk_double_click(KitGtkClick *last, GtkWidget *widget, GdkEventButton *event) {
    if (event->button != 1) { last->time = 0; return FALSE; }
    guint ms, distance;
    g_object_get(gtk_widget_get_settings(widget), "gtk-double-click-time", &ms,
                 "gtk-double-click-distance", &distance, NULL);
    if (last->time && event->time - last->time <= ms &&
        fabs(event->x - last->x) <= distance && fabs(event->y - last->y) <= distance) {
        last->time = 0;
        return TRUE;
    }
    *last = (KitGtkClick){event->time, event->x, event->y};
    return FALSE;
}

// Pass NULL for steps to get logical units in an embedded view. A standalone
// window requests discrete steps so the common window code can scale those once.
static inline gboolean marki_gtk_scroll(GdkEvent *event, double *dx, double *dy, gboolean *steps) {
    gboolean zoom = event->scroll.state & GDK_CONTROL_MASK;
    gboolean discrete = !gdk_event_get_scroll_deltas(event, dx, dy);
    if (steps) *steps = discrete;
    if (discrete) {
        double step = steps ? 1 : zoom ? 36 : 72;
        *dx = *dy = 0;
        switch (event->scroll.direction) {
            case GDK_SCROLL_UP: *dy = -step; break;
            case GDK_SCROLL_DOWN: *dy = step; break;
            case GDK_SCROLL_LEFT: *dx = -step; break;
            case GDK_SCROLL_RIGHT: *dx = step; break;
            default: return FALSE;
        }
    } else {
        *dx *= 32;
        *dy *= 32;
    }
    if ((event->scroll.state & GDK_SHIFT_MASK) && !zoom && *dx == 0) { *dx = *dy; *dy = 0; }
    return *dx != 0 || *dy != 0;
}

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

// GTK 3 can focus the location entry on Ctrl+L before the header is mapped.
// Realize it before GtkWindow forwards the key releases to the new focus.
static inline void marki_gtk_chooser_focus(GtkWindow *panel, GtkWidget *focus, gpointer data) {
    (void)data;
    if (focus && GTK_IS_ENTRY(focus) && !gtk_widget_get_realized(focus) &&
        gtk_widget_get_mapped(GTK_WIDGET(panel)) && gtk_window_get_focus(panel) == focus &&
        gtk_widget_get_toplevel(focus) == GTK_WIDGET(panel) && gtk_widget_is_visible(focus))
        gtk_widget_realize(focus);
}

// Call before showing a GtkFileChooserDialog. The host retains its settings
// and owns the dialog. A per-dialog marker also covers separate C translation units.
static inline void marki_gtk_prepare_chooser(GtkWidget *dialog) {
    g_return_if_fail(GTK_IS_FILE_CHOOSER_DIALOG(dialog));
    const char *key = "io.github.hshevin.marki.chooser-focus";
    if (g_object_get_data(G_OBJECT(dialog), key)) return;
    g_signal_connect_after(dialog, "set-focus", G_CALLBACK(marki_gtk_chooser_focus), NULL);
    g_object_set_data(G_OBJECT(dialog), key, GINT_TO_POINTER(1));
}

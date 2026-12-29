#pragma once

// Retain only this realization. A later GtkWindow realization cannot inherit the binding.
#define TOOL_OWNER "io.github.hshevin.marki.toolWindow"
void *marki_gtk_tool_bind(void *source) {
    GdkWindow *window = NULL;
    if (GTK_IS_WINDOW(source))
        window = gtk_widget_get_window(GTK_WIDGET(source));
    else if (GDK_IS_WINDOW(source))
        window = GDK_WINDOW(source);
    if (!window || gdk_window_is_destroyed(window) || g_object_get_data(G_OBJECT(window), TOOL_OWNER))
        return NULL;
    GdkWindowType type = gdk_window_get_window_type(window);
    if (type != GDK_WINDOW_TOPLEVEL && type != GDK_WINDOW_TEMP) return NULL;
    g_object_set_data(G_OBJECT(window), TOOL_OWNER, g_thread_self());
    return g_object_ref(window);
}

int marki_gtk_tool_live(void *handle) {
    GdkWindow *window = handle;
    return window && g_object_get_data(G_OBJECT(window), TOOL_OWNER) == g_thread_self() &&
        !gdk_window_is_destroyed(window) && !gdk_display_is_closed(gdk_window_get_display(window));
}

void marki_gtk_tool_release(void *handle) {
    g_object_set_data(G_OBJECT(handle), TOOL_OWNER, NULL);
    g_object_unref(handle);
}

// Never derive global coordinates from a Wayland origin (it can look like a valid zero).
int marki_gtk_tool_mode(void *handle) {
    GdkWindow *window = handle;
    const char *name = G_OBJECT_TYPE_NAME(gdk_window_get_display(window));
    if (g_str_equal(name, "GdkX11Display")) return 1;
    if (g_str_equal(name, "GdkWaylandDisplay") &&
        gdk_window_get_window_type(window) == GDK_WINDOW_TOPLEVEL) return 2;
    return 0;
}

int marki_gtk_tool_frame(void *handle, KitDesktopFrame *out, int origin) {
    GdkWindow *window = handle;
    int x = 0, y = 0;
    if (origin && (marki_gtk_tool_mode(window) != 1 || !gdk_window_get_origin(window, &x, &y))) return 0;
    *out = (KitDesktopFrame){x, y, gdk_window_get_width(window), gdk_window_get_height(window), 1, 0, 0};
    return out->width > 0 && out->height > 0;
}

int marki_gtk_tool_place(void *handle, int x, int y, int width, int height) {
    GdkWindow *window = handle;
    if (marki_gtk_tool_mode(window) != 1) return 0;
    // X11 sends signed 16-bit origins. Check physical ranges before GDK applies its scale.
    int scale = gdk_window_get_scale_factor(window);
    if (scale < 1 || x < G_MININT16 / scale || x > G_MAXINT16 / scale ||
        y < G_MININT16 / scale || y > G_MAXINT16 / scale ||
        width < 1 || height < 1 || width > G_MAXINT16 / scale || height > G_MAXINT16 / scale) return 0;
    g_object_ref(window);
    gdk_window_move_resize(window, x, y, width, height);
    g_object_unref(window);
    return 1;
}

int marki_gtk_tool_request(void *handle, int dx, int dy, int button, unsigned timestamp) {
    GdkWindow *window = handle;
    if (marki_gtk_tool_mode(window) != 2 || !gdk_window_is_viewable(window)) return 0;
    GdkWindowEdge edge;
    if (dy < 0) edge = dx < 0 ? GDK_WINDOW_EDGE_NORTH_WEST : dx > 0 ? GDK_WINDOW_EDGE_NORTH_EAST : GDK_WINDOW_EDGE_NORTH;
    else if (dy > 0) edge = dx < 0 ? GDK_WINDOW_EDGE_SOUTH_WEST : dx > 0 ? GDK_WINDOW_EDGE_SOUTH_EAST : GDK_WINDOW_EDGE_SOUTH;
    else edge = dx < 0 ? GDK_WINDOW_EDGE_WEST : GDK_WINDOW_EDGE_EAST;

    // A copied timestamp is not authority to start another drag. Require the live button
    // event and its device, and allow events delivered by children of this top-level only.
    GdkEvent *event = gtk_get_current_event();
    if (!event) return 0;
    GdkDevice *device = gdk_event_get_device(event);
    gboolean accepted = event->type == GDK_BUTTON_PRESS && !event->any.send_event && device &&
        event->button.window && gdk_window_get_toplevel(event->button.window) == window &&
        event->button.button == (guint)button && (!timestamp || timestamp == event->button.time);
    if (accepted) {
        g_object_ref(window);
        gdk_window_begin_resize_drag_for_device(window, edge, device, button,
            (int)round(event->button.x_root), (int)round(event->button.y_root), event->button.time);
        g_object_unref(window);
    }
    gdk_event_free(event);
    return accepted;
}
#undef TOOL_OWNER

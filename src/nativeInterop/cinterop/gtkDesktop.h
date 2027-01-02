#pragma once

// GTK3 exposes a global logical grid on X11. Wayland positions toplevels itself and does
// not give clients reliable global coordinates, even when get_origin appears to succeed.
static gboolean desktop_coordinates(Kit *w) {
    if (!w->window) return FALSE;
    GdkDisplay *display = gtk_widget_get_display(w->window);
    return display && g_str_equal(G_OBJECT_TYPE_NAME(display), "GdkX11Display");
}

static int desktop_order(Kit *w) {
    // The transient can cover its owner while the owner still has the keyboard and pointer grab.
    // An EWMH window manager supplies the actual stacking order, bottom first.
    GList *stack = gdk_screen_get_window_stack(gtk_widget_get_screen(w->window));
    int index = g_list_index(stack, gtk_widget_get_window(w->window));
    g_list_free_full(stack, g_object_unref);
    if (index >= 0) return -index;
    // Bare X servers have no stacking hint. Prefer palettes over the parent in an overlap.
    if (!gtk_window_get_transient_for(GTK_WINDOW(w->window))) return 2;
    return gtk_window_is_active(GTK_WINDOW(w->window)) ? 0 : 1;
}

int marki_desktop_frame(void *window, KitDesktopFrame *out) {
    Kit *w = window;
    if (!desktop_coordinates(w) || !w->canvas) return 0;
    GdkWindow *canvas = gtk_widget_get_window(w->canvas);
    int x, y;
    if (!canvas || !gdk_window_get_origin(canvas, &x, &y)) return 0;
    int visible = gtk_widget_get_mapped(w->canvas) &&
        !(gdk_window_get_state(gtk_widget_get_window(w->window)) & GDK_WINDOW_STATE_ICONIFIED);
    *out = (KitDesktopFrame){x, y, gtk_widget_get_allocated_width(w->canvas),
        gtk_widget_get_allocated_height(w->canvas), 1, visible, desktop_order(w)};
    return 1;
}

int marki_desktop_screen(void *window, double x, double y, KitDesktopFrame *out) {
    Kit *w = window;
    if (!desktop_coordinates(w)) return 0;
    GdkDisplay *display = gtk_widget_get_display(w->window);
    GdkMonitor *monitor = gdk_display_get_monitor_at_point(display, (int)round(x), (int)round(y));
    if (!monitor) return 0;
    GdkRectangle area;
    gdk_monitor_get_workarea(monitor, &area);
    if (area.width <= 0 || area.height <= 0) return 0;
    *out = (KitDesktopFrame){area.x, area.y, area.width, area.height, 1, 1, 0};
    return 1;
}

int marki_desktop_place(void *window, double x, double y, double width, double height) {
    Kit *w = window;
    KitDesktopFrame screen;
    if (!marki_desktop_screen(w, x, y, &screen)) return 0;
    GtkWindow *top = GTK_WINDOW(w->window);
    // The stored anchor is the client origin. Using frame gravity before the first map
    // would add the title bar and borders again on every preset restore.
    gtk_window_set_gravity(top, GDK_GRAVITY_STATIC);
    int left = 0, up = 0, right = 0, down = 0;
    KitDesktopFrame client;
    if (marki_desktop_frame(w, &client) && client.visible) {
        GdkRectangle outer;
        gdk_window_get_frame_extents(gtk_widget_get_window(w->window), &outer);
        left = MAX(0, (int)client.x - outer.x);
        up = MAX(0, (int)client.y - outer.y);
        right = MAX(0, outer.width - left - (int)client.width);
        down = MAX(0, outer.height - up - (int)client.height);
    }
    int cw = MAX(1, MIN((int)round(width), (int)screen.width - left - right));
    int ch = MAX(1, MIN((int)round(height), (int)screen.height - up - down));
    int px = MAX(screen.x, MIN(round(x) - left, screen.x + screen.width - cw - left - right));
    int py = MAX(screen.y, MIN(round(y) - up, screen.y + screen.height - ch - up - down));
    gtk_window_move(top, px + left, py + up);
    gtk_window_resize(top, cw, ch);
    return 1;
}

void marki_desktop_show(void *parent, void *child, int visible, void (*closed)(void *)) {
    Kit *root = parent, *w = child;
    w->child_closed = closed;
    gtk_window_set_transient_for(GTK_WINDOW(w->window), GTK_WINDOW(root->window));
    if (!visible) return;
    gtk_widget_show_all(w->window);
    gtk_widget_grab_focus(w->canvas);
}

void marki_desktop_activate(void *window) {
    Kit *w = window;
    if (w->window) gtk_window_present(GTK_WINDOW(w->window));
}

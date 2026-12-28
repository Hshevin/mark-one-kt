#pragma once

// GtkLayout gives this branch a clipping GdkWindow. Its inner GtkFixed keeps the
// full logical origin when the containing view scrolls part of the child away.
typedef struct {
    GtkWidget *plane, *inner, *canvas;
    GdkRectangle clip;
} NativePlane;

static const char plane_key[] = "marki-native-plane";

int marki_child_win32(void) { return 0; }
void *marki_child_open(void *window, void *hwnd) {
    (void)hwnd;
    Kit *kit = window;
    if (!kit || !kit->overlay || !kit->canvas) return NULL;
    NativePlane *p = g_new0(NativePlane, 1);
    p->canvas = g_object_ref(kit->canvas);
    p->plane = g_object_ref_sink(gtk_layout_new(NULL, NULL));
    p->inner = g_object_ref_sink(gtk_fixed_new());
    gtk_widget_set_no_show_all(p->plane, TRUE);
    g_object_set_data(G_OBJECT(p->plane), plane_key, p);
    gtk_layout_put(GTK_LAYOUT(p->plane), p->inner, 0, 0);
    gtk_widget_show(p->inner);
    gtk_overlay_add_overlay(GTK_OVERLAY(kit->overlay), p->plane);
    return p;
}

void *marki_child_parent(void *plane) { return ((NativePlane *)plane)->inner; }

int marki_child_focused(void *plane) {
    NativePlane *p = plane;
    GtkWidget *root = gtk_widget_get_toplevel(p->plane);
    GtkWidget *focus = GTK_IS_WINDOW(root) ? gtk_window_get_focus(GTK_WINDOW(root)) : NULL;
    return focus && (focus == p->plane || gtk_widget_is_ancestor(focus, p->plane));
}

void marki_child_return_focus(void *plane) {
    NativePlane *p = plane;
    if (marki_child_focused(p) && gtk_widget_get_mapped(p->canvas)) gtk_widget_grab_focus(p->canvas);
}

void marki_child_place(void *plane, double x, double y, double w, double h,
                       double left, double top, double right, double bottom, double density) {
    (void)density; // GtkWidget coordinates already use the toplevel's logical units.
    NativePlane *p = plane;
    p->clip.x = (gint)ceil(left);
    p->clip.y = (gint)ceil(top);
    p->clip.width = MAX(1, (gint)floor(right) - p->clip.x);
    p->clip.height = MAX(1, (gint)floor(bottom) - p->clip.y);
    gtk_widget_set_size_request(p->inner, (gint)ceil(w), (gint)ceil(h));
    gtk_layout_move(GTK_LAYOUT(p->plane), p->inner,
        (gint)round(x) - p->clip.x, (gint)round(y) - p->clip.y);
    gtk_widget_queue_resize(p->plane);
}

void marki_child_visible(void *plane, int visible) {
    NativePlane *p = plane;
    if (!visible) marki_child_return_focus(p);
    gtk_widget_set_sensitive(p->plane, visible != 0);
    gtk_widget_set_visible(p->plane, visible != 0);
}

void marki_child_close(void *plane) {
    NativePlane *p = plane;
    g_object_set_data(G_OBJECT(p->plane), plane_key, NULL);
    if (gtk_widget_get_parent(p->plane)) retire_widget(p->plane);
    g_object_unref(p->plane);
    g_object_unref(p->inner);
    g_object_unref(p->canvas);
    g_free(p);
}

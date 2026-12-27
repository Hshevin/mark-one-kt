// An embedding application owns the widget and keeps click state per view.
#include <marki/gtk-host.h>

typedef struct {
    KitGtkClick last;
    gboolean dark;
    double dx, dy;
} View;

gboolean handle_event(GtkWidget *canvas, GdkEvent *event, View *view) {
    view->dark = marki_system_dark(gtk_widget_get_toplevel(canvas));
    switch (event->type) {
        case GDK_KEY_PRESS:
        case GDK_KEY_RELEASE: {
            char ascii[2];
            const char *key = marki_gtk_key_name(event->key.keyval, ascii);
            return key && g_str_equal(key, "+");
        }
        case GDK_BUTTON_PRESS:
            return marki_gtk_double_click(&view->last, canvas, &event->button);
        case GDK_SCROLL:
            return marki_gtk_scroll(event, &view->dx, &view->dy, NULL);
        default:
            return FALSE;
    }
}

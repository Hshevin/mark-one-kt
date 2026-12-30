// An embedding application owns the widget and keeps click state per view.
#include <marki/gtk-host.h>

typedef struct {
    KitGtkClick last;
    gboolean dark, current, drawing, painted_since_map;
    double dx, dy;
} View;

// Set painted_since_map after the normal draw completes and clear it on unmap.
// A synchronous draw can release the view, so do not use it after the call.
void refresh_for_input(GtkWidget *canvas, const View *view) {
    if (view->current && !view->drawing && view->painted_since_map)
        marki_gtk_refresh_canvas(canvas);
}

GtkWidget *file_picker(GtkWindow *parent, GtkFileFilter *filter) {
    GtkWidget *dialog = gtk_file_chooser_dialog_new("Open", parent, GTK_FILE_CHOOSER_ACTION_OPEN,
        "_Cancel", GTK_RESPONSE_CANCEL, "_Open", GTK_RESPONSE_ACCEPT, NULL);
    marki_gtk_prepare_chooser(dialog);
    gtk_file_chooser_set_select_multiple(GTK_FILE_CHOOSER(dialog), TRUE);
    gtk_file_chooser_add_filter(GTK_FILE_CHOOSER(dialog), filter);
    return dialog;
}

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

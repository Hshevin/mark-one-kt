// Test-only drag source. The consumer and this independent GTK process run under one private Xvfb.
#include <gtk/gtk.h>

static int batch;

static void started(GtkWidget *widget, GdkDragContext *context, gpointer data) {
    (void)widget; (void)context; (void)data;
    ++batch;
}

static void provide(GtkWidget *widget, GdkDragContext *context, GtkSelectionData *selection,
                    guint info, guint time, gpointer data) {
    (void)widget; (void)context; (void)info; (void)time;
    gchar **files = data;
    gchar *first[] = { files[0], "https://example.org/ignored", "file://remote/share", files[1], NULL };
    gchar *second[] = { files[2], NULL };
    g_assert_true(gtk_selection_data_set_uris(selection, batch == 1 ? first : second));
}

int main(int argc, char **argv) {
    gtk_init(&argc, &argv);
    g_assert_cmpint(argc, ==, 4);
    gchar *files[3];
    for (int i = 0; i < 3; ++i) {
        files[i] = g_filename_to_uri(argv[i + 1], NULL, NULL);
        g_assert_nonnull(files[i]);
    }
    GtkWidget *window = gtk_window_new(GTK_WINDOW_TOPLEVEL);
    gtk_window_set_title(GTK_WINDOW(window), "MarkI Drag Source");
    gtk_window_set_default_size(GTK_WINDOW(window), 180, 100);
    GtkWidget *area = gtk_event_box_new();
    gtk_container_add(GTK_CONTAINER(window), area);
    GtkTargetEntry type = { "text/uri-list", 0, 0 };
    gtk_drag_source_set(area, GDK_BUTTON1_MASK, &type, 1, GDK_ACTION_COPY);
    g_signal_connect(area, "drag-begin", G_CALLBACK(started), NULL);
    g_signal_connect(area, "drag-data-get", G_CALLBACK(provide), files);
    gtk_widget_show_all(window);
    gtk_main();
    return 0;
}

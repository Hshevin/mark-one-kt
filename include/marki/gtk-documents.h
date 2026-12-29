#pragma once

#include <gtk/gtk.h>

G_BEGIN_DECLS

/* Borrow the application's GTK main loop. x == G_MININT leaves placement to
 * the compositor. The caller owns its signals, CSS, page data and activation. */
static inline GtkWidget *marki_gtk_document_window(GtkApplication *app, int x, int y, int width,
                                                   int height, int min_width, int min_height) {
    if (width <= 0 || height <= 0 || min_width < 0 || min_height < 0) return NULL;
    GdkDisplay *display = gdk_display_get_default();
    if (!display) return NULL;
    const gboolean automatic = x == G_MININT;
    GdkMonitor *monitor = automatic ? gdk_display_get_primary_monitor(display)
                                    : gdk_display_get_monitor_at_point(display, x, y);
    if (!monitor && gdk_display_get_n_monitors(display)) monitor = gdk_display_get_monitor(display, 0);
    width = MAX(width, min_width);
    height = MAX(height, min_height);
    if (monitor) {
        GdkRectangle work;
        gdk_monitor_get_workarea(monitor, &work);
        width = MIN(width, MAX(min_width, work.width));
        height = MIN(height, MAX(min_height, work.height));
        if (!automatic) {
            x = (int)CLAMP((gint64)x, work.x, (gint64)work.x + MAX(0, work.width - width));
            y = (int)CLAMP((gint64)y, work.y, (gint64)work.y + MAX(0, work.height - height));
        }
    }
    GtkWidget *window = app ? gtk_application_window_new(app) : gtk_window_new(GTK_WINDOW_TOPLEVEL);
    gtk_window_set_default_size(GTK_WINDOW(window), width, height);
    gtk_widget_set_size_request(window, min_width, min_height);
    if (!automatic) gtk_window_move(GTK_WINDOW(window), x, y);
    GtkWidget *book = gtk_notebook_new();
    gtk_notebook_set_scrollable(GTK_NOTEBOOK(book), TRUE);
    gtk_notebook_set_show_border(GTK_NOTEBOOK(book), FALSE);
    gtk_notebook_set_show_tabs(GTK_NOTEBOOK(book), FALSE);
    gtk_container_add(GTK_CONTAINER(window), book);
    gtk_widget_show(book);
    return window;
}

static inline GtkNotebook *marki_gtk_document_book(GtkWidget *window) {
    if (!GTK_IS_WINDOW(window)) return NULL;
    GtkWidget *child = gtk_bin_get_child(GTK_BIN(window));
    return GTK_IS_NOTEBOOK(child) ? GTK_NOTEBOOK(child) : NULL;
}

/* GTK can emit switch-page and page-reordered synchronously. Query the actual
 * index after these callbacks. Never pass -1 to remove_page for a missing tab. */
static inline int marki_gtk_document_insert(GtkNotebook *book, GtkWidget *page, GtkWidget *label, int at) {
    if (!GTK_IS_NOTEBOOK(book) || !GTK_IS_WIDGET(page) || gtk_widget_get_parent(page) ||
        at < -1 || at > gtk_notebook_get_n_pages(book)) return -1;
    g_object_ref(book);
    g_object_ref(page);
    gtk_notebook_insert_page(book, page, label, at);
    gtk_notebook_set_show_tabs(book, gtk_notebook_get_n_pages(book) > 1);
    const int result = gtk_notebook_page_num(book, page);
    g_object_unref(page);
    g_object_unref(book);
    return result;
}

static inline gboolean marki_gtk_document_present(GtkWidget *window, GtkWidget *page, const char *title) {
    GtkNotebook *book = marki_gtk_document_book(window);
    if (!book || !GTK_IS_WIDGET(page)) return FALSE;
    const int index = gtk_notebook_page_num(book, page);
    if (index < 0) return FALSE;
    g_object_ref(window);
    g_object_ref(book);
    g_object_ref(page);
    gtk_notebook_set_current_page(book, index);
    const int current = gtk_notebook_page_num(book, page);
    gboolean selected = current >= 0 && current == gtk_notebook_get_current_page(book) &&
                        gtk_widget_get_parent(GTK_WIDGET(book)) == window;
    if (selected && title) gtk_window_set_title(GTK_WINDOW(window), title);
    if (selected && gtk_widget_get_parent(GTK_WIDGET(book)) == window) gtk_window_present(GTK_WINDOW(window));
    selected = selected && gtk_widget_get_parent(GTK_WIDGET(book)) == window &&
               gtk_notebook_get_nth_page(book, gtk_notebook_get_current_page(book)) == page;
    g_object_unref(page);
    g_object_unref(book);
    g_object_unref(window);
    return selected;
}

/* At zero, withdraw the window from host registries before calling destroy.
 * For transfer, retain page and label across removal and insertion. */
static inline int marki_gtk_document_remove(GtkNotebook *book, GtkWidget *page) {
    if (!GTK_IS_NOTEBOOK(book) || !GTK_IS_WIDGET(page)) return -1;
    const int index = gtk_notebook_page_num(book, page);
    if (index < 0) return -1;
    g_object_ref(book);
    gtk_notebook_remove_page(book, index);
    gtk_notebook_set_show_tabs(book, gtk_notebook_get_n_pages(book) > 1);
    const int count = gtk_notebook_get_n_pages(book);
    g_object_unref(book);
    return count;
}

static inline void marki_gtk_document_destroy(GtkWidget *window) {
    if (GTK_IS_WINDOW(window)) gtk_widget_destroy(window);
}

G_END_DECLS

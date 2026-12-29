/* cc -std=c11 -Wall -Werror -Iinclude checks/consumer/gtk/documents.c $(pkg-config --cflags --libs gtk+-3.0) */
#include <marki/gtk-documents.h>

static int switches, inserted, removed;

static void on_switch(GtkNotebook *book, GtkWidget *page, guint index, gpointer data) {
    (void)data;
    g_assert_cmpint(gtk_notebook_page_num(book, page), ==, (int)index);
    switches++;
}

static void on_add(GtkNotebook *book, GtkWidget *page, guint index, gpointer data) {
    (void)data;
    inserted++;
    if (index == 1) gtk_notebook_reorder_child(book, page, 0);
}

static void on_remove(GtkNotebook *book, GtkWidget *page, guint index, gpointer data) {
    (void)index;
    (void)data;
    g_assert_cmpint(gtk_notebook_page_num(book, page), ==, -1);
    removed++;
}

int main(int argc, char **argv) {
    gtk_init(&argc, &argv);
    GtkWidget *win = marki_gtk_document_window(NULL, G_MININT, 0, 640, 480, 300, 200);
    GtkWidget *other = marki_gtk_document_window(NULL, -120, 20, 320, 240, 200, 160);
    GtkNotebook *book = marki_gtk_document_book(win);
    GtkNotebook *next = marki_gtk_document_book(other);
    g_assert_true(GTK_IS_NOTEBOOK(book) && GTK_IS_NOTEBOOK(next));
    g_signal_connect_after(book, "switch-page", G_CALLBACK(on_switch), NULL);
    g_signal_connect(book, "page-added", G_CALLBACK(on_add), NULL);
    g_signal_connect(book, "page-removed", G_CALLBACK(on_remove), NULL);
    GtkWidget *first = gtk_entry_new(), *second = gtk_label_new("Value");
    GtkWidget *label = gtk_label_new("Second");
    gtk_widget_show(first);
    gtk_widget_show(second);
    gtk_widget_show(label);
    g_assert_cmpint(marki_gtk_document_insert(book, first, NULL, 0), ==, 0);
    g_assert_false(gtk_notebook_get_show_tabs(book));
    g_assert_cmpint(marki_gtk_document_insert(book, second, label, 1), ==, 0);
    g_assert_cmpint(inserted, ==, 2);
    g_assert_true(gtk_notebook_get_show_tabs(book));
    g_assert_false(marki_gtk_document_present(other, first, "Wrong owner"));
    g_assert_cmpint(marki_gtk_document_remove(next, first), ==, -1);
    g_assert_true(marki_gtk_document_present(win, second, "Second"));
    g_assert_cmpstr(gtk_window_get_title(GTK_WINDOW(win)), ==, "Second");
    g_assert_cmpint(switches, >=, 2);
    g_object_ref(second);
    g_object_ref(label);
    g_assert_cmpint(marki_gtk_document_remove(book, second), ==, 1);
    g_assert_cmpint(marki_gtk_document_remove(book, second), ==, -1);
    g_assert_false(gtk_notebook_get_show_tabs(book));
    g_assert_cmpint(marki_gtk_document_insert(next, second, label, -1), ==, 0);
    g_object_unref(second);
    g_object_unref(label);
    g_assert_true(marki_gtk_document_present(other, second, "Moved"));
    g_assert_cmpint(marki_gtk_document_remove(book, first), ==, 0);
    g_assert_cmpint(removed, ==, 2);
    marki_gtk_document_destroy(win);
    g_assert_cmpint(marki_gtk_document_remove(next, second), ==, 0);
    marki_gtk_document_destroy(other);
    g_print("Documents: %d switches, synchronous reorder, detach, migrate, close\n", switches);
    return 0;
}

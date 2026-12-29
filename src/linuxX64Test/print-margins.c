// No printer is selected. Compare MarkI's full-page coordinates to GTK's own inset drawing.
#include <gtk/gtk.h>
#include <math.h>
#include "window.h"

static gboolean hardware;
static gboolean test_margins(GtkPrintContext *ctx, double *t, double *b, double *l, double *r) {
    g_assert_false(gtk_print_context_get_hard_margins(ctx, t, b, l, r)); // export has no PPD
    if (!hardware) return FALSE;
    *l = 37; *t = 11; *r = 53; *b = 23;
    return TRUE;
}
typedef struct { GtkWidget *window; } Kit;
#define gtk_print_context_get_hard_margins test_margins
#include "gtkPrint.h"
#undef gtk_print_context_get_hard_margins

typedef struct { double x, y, w, h; } Box;
static const Box expected[] = {
    {37,11,522,758}, {23,37,758,522}, {53,23,522,758}, {11,53,758,522}
};
static int direction;
static Box actual;
static double origin_x, origin_y;
static void near_value(double a, double b) { g_assert_cmpfloat_with_epsilon(a, b, .001); }

static int layout(void *owner, double width, double height, double x, double y, double w, double h) {
    (void)owner;
    const Box e = expected[direction];
    near_value(width, direction % 2 ? 792 : 612);
    near_value(height, direction % 2 ? 612 : 792);
    near_value(x, e.x); near_value(y, e.y); near_value(w, e.w); near_value(h, e.h);
    actual = (Box){x, y, w, h};
    return 1;
}

static void mark(cairo_t *cr, double x, double y) {
    cairo_set_source_rgb(cr, 1, 0, 0);
    cairo_rectangle(cr, x, y, 6, 6);
    cairo_fill(cr);
}

static void reference(GtkPrintOperation *op, GtkPrintContext *context, gint page, gpointer data) {
    (void)op; (void)page; (void)data;
    cairo_t *cr = gtk_print_context_get_cairo_context(context);
    near_value(gtk_print_context_get_width(context), expected[direction].w);
    near_value(gtk_print_context_get_height(context), expected[direction].h);
    origin_x = origin_y = 0;
    cairo_user_to_device(cr, &origin_x, &origin_y);
    mark(cr, 0, 0);
}

static int draw(void *owner, void *context, int page) {
    (void)owner;
    g_assert_cmpint(page, ==, 1);
    double x = actual.x, y = actual.y;
    cairo_user_to_device(context, &x, &y);
    near_value(x, origin_x); near_value(y, origin_y);
    mark(context, actual.x, actual.y);
    return 1;
}

int main(int argc, char **argv) {
    gtk_init(&argc, &argv);
    for (direction = 0; direction < 4; ++direction) for (int mode = 0; mode < 3; ++mode) {
        GtkPrintOperation *op = gtk_print_operation_new();
        GtkPageSetup *s = gtk_page_setup_new();
        GtkPaperSize *p = gtk_paper_size_new(GTK_PAPER_NAME_LETTER);
        gtk_page_setup_set_paper_size_and_default_margins(s, p);
        gtk_paper_size_free(p);
        hardware = mode == 2;
        if (!hardware) {
            gtk_page_setup_set_left_margin(s, 37, GTK_UNIT_POINTS);
            gtk_page_setup_set_right_margin(s, 53, GTK_UNIT_POINTS);
            gtk_page_setup_set_top_margin(s, 11, GTK_UNIT_POINTS);
            gtk_page_setup_set_bottom_margin(s, 23, GTK_UNIT_POINTS);
        }
        gtk_page_setup_set_orientation(s, direction);
        gtk_print_operation_set_default_page_setup(op, s);
        gtk_print_operation_set_unit(op, GTK_UNIT_POINTS);
        gtk_print_operation_set_use_full_page(op, mode != 0);
        char *name = g_strdup_printf("orientation-%d-%d.pdf", direction, mode);
        gtk_print_operation_set_export_filename(op, name);
        gtk_print_operation_set_n_pages(op, 1);
        KitGtkPrint job = {NULL, layout, draw, FALSE, 0};
        if (mode) {
            g_signal_connect(op, "begin-print", G_CALLBACK(begin_print), &job);
            g_signal_connect(op, "draw-page", G_CALLBACK(print_page), &job);
        } else g_signal_connect(op, "draw-page", G_CALLBACK(reference), NULL);
        GtkPrintOperationResult result = gtk_print_operation_run(op, GTK_PRINT_OPERATION_ACTION_EXPORT, NULL, NULL);
        g_assert_cmpint(result, ==, GTK_PRINT_OPERATION_RESULT_APPLY);
        g_assert_true(!mode || job.pages == 1);
        g_print("%s origin %.3f,%.3f\n", name, origin_x, origin_y);
        g_free(name);
        g_object_unref(s);
        g_object_unref(op);
    }
}

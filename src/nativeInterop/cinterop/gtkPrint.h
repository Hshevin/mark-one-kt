#pragma once

typedef struct {
    void *owner;
    KitPaginate paginate;
    KitPrintPage draw;
    gboolean stopped;
    int pages;
} KitGtkPrint;

static void begin_print(GtkPrintOperation *op, GtkPrintContext *context, gpointer data) {
    KitGtkPrint *job = data;
    GtkPageSetup *setup = gtk_print_context_get_page_setup(context);
    double width = gtk_print_context_get_width(context), height = gtk_print_context_get_height(context);
    double top, bottom, left, right;
    if (!gtk_print_context_get_hard_margins(context, &top, &bottom, &left, &right)) {
        top = gtk_page_setup_get_top_margin(setup, GTK_UNIT_POINTS);
        bottom = gtk_page_setup_get_bottom_margin(setup, GTK_UNIT_POINTS);
        left = gtk_page_setup_get_left_margin(setup, GTK_UNIT_POINTS);
        right = gtk_page_setup_get_right_margin(setup, GTK_UNIT_POINTS);
    }
    // GTK 3 supplies physical edges for both the paper setup and the printer (PPD).
    // Width and height already follow the page orientation. Rotate the edges once,
    // leaving the device rotation to GTK's Cairo transform.
    double x = left, y = top, w = width - left - right, h = height - top - bottom;
    switch (gtk_page_setup_get_orientation(setup)) {
        case GTK_PAGE_ORIENTATION_PORTRAIT: break;
        case GTK_PAGE_ORIENTATION_REVERSE_PORTRAIT: x = right; y = bottom; break;
        case GTK_PAGE_ORIENTATION_LANDSCAPE:
            x = bottom; y = left; w = width - top - bottom; h = height - left - right; break;
        case GTK_PAGE_ORIENTATION_REVERSE_LANDSCAPE:
            x = top; y = right; w = width - top - bottom; h = height - left - right; break;
    }
    job->pages = job->paginate(job->owner, width, height, x, y, w, h);
    if (job->pages > 0) gtk_print_operation_set_n_pages(op, job->pages);
    else {
        job->stopped = TRUE;
        gtk_print_operation_cancel(op);
    }
}

static void print_page(GtkPrintOperation *op, GtkPrintContext *context, gint page, gpointer data) {
    KitGtkPrint *job = data;
    cairo_t *cr = gtk_print_context_get_cairo_context(context);
    if (job->stopped || !job->draw(job->owner, cr, page + 1) || cairo_status(cr) != CAIRO_STATUS_SUCCESS) {
        job->stopped = TRUE;
        gtk_print_operation_cancel(op);
    }
}

int marki_print(void *window, void *owner, const char *title, int paper, int landscape, KitPaginate paginate,
                KitPrintPage draw, int (*active)(void *), const char *progress, const char *cancel,
                const char *output, char **error) {
    (void)active; (void)progress; (void)cancel; // GTK handles its own print UI.
    GtkWindow *parent = window ? GTK_WINDOW(window) : NULL;
    if (output ? !gtk_init_check(NULL, NULL) : !parent) return -1;
    GtkPrintOperation *op = gtk_print_operation_new();
    gtk_print_operation_set_allow_async(op, FALSE);
    gtk_print_operation_set_job_name(op, title);
    gtk_print_operation_set_unit(op, GTK_UNIT_POINTS);
    gtk_print_operation_set_use_full_page(op, TRUE);
    gtk_print_operation_set_embed_page_setup(op, TRUE);
    GtkPageSetup *setup = gtk_page_setup_new();
    const char *sizes[] = { GTK_PAPER_NAME_A4, GTK_PAPER_NAME_LETTER, GTK_PAPER_NAME_LEGAL, GTK_PAPER_NAME_A3 };
    if (paper >= 0 && (unsigned)paper < G_N_ELEMENTS(sizes)) {
        GtkPaperSize *size = gtk_paper_size_new(sizes[paper]);
        gtk_page_setup_set_paper_size_and_default_margins(setup, size);
        gtk_paper_size_free(size);
    }
    if (landscape >= 0)
        gtk_page_setup_set_orientation(setup, landscape ? GTK_PAGE_ORIENTATION_LANDSCAPE : GTK_PAGE_ORIENTATION_PORTRAIT);
    gtk_print_operation_set_default_page_setup(op, setup);
    g_object_unref(setup);
    KitGtkPrint job = {owner, paginate, draw, FALSE, 0};
    g_signal_connect(op, "begin-print", G_CALLBACK(begin_print), &job);
    g_signal_connect(op, "draw-page", G_CALLBACK(print_page), &job);
    if (output) gtk_print_operation_set_export_filename(op, output);
    GError *failure = NULL;
    GtkPrintOperationResult result = gtk_print_operation_run(op, output ? GTK_PRINT_OPERATION_ACTION_EXPORT
        : GTK_PRINT_OPERATION_ACTION_PRINT_DIALOG, parent, &failure);
    g_signal_handlers_disconnect_by_data(op, &job);
    if (failure) {
        *error = g_strdup(failure->message);
        g_error_free(failure);
    }
    g_object_unref(op);
    if (job.stopped) return -1;
    if (result == GTK_PRINT_OPERATION_RESULT_CANCEL) return 0;
    return result == GTK_PRINT_OPERATION_RESULT_APPLY && job.pages > 0 ? 1 : -1;
}

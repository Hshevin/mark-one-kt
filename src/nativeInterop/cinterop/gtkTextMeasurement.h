#pragma once

// One comparison per UI region, without shaping a sample string or retaining a Cairo target.
// A widget's pre-paint PangoContext is not equivalent to the draw-time Cairo font map.
typedef struct {
    GWeakRef source;
    guint serial;
    guint64 epoch;
    cairo_matrix_t matrix;
    double sx, sy, dpi;
    PangoLanguage *language;
    cairo_font_options_t *options, *next, *overrides;
} TextEnvironment;

static void free_text_environment(gpointer data) {
    TextEnvironment *last = data;
    g_weak_ref_clear(&last->source);
    cairo_font_options_destroy(last->options);
    cairo_font_options_destroy(last->next);
    cairo_font_options_destroy(last->overrides);
    g_free(last);
}

// Reuse exactly the same metrics for input-only layout. A widget's own context may
// disagree with the Cairo target even at the same logical density.
static gboolean layout_current(Kit *w) {
    if (!w || !w->measure || !w->canvas) return FALSE;
    PangoFontMap *map = pango_cairo_font_map_get_default();
    return map && pango_context_get_font_map(w->measure) == map &&
        w->measure_scale == gtk_widget_get_scale_factor(w->canvas) &&
        w->measure_serial == pango_context_get_serial(w->measure) &&
        w->measure_language == pango_language_get_default() &&
        w->measure_dpi == pango_cairo_font_map_get_resolution(PANGO_CAIRO_FONT_MAP(map)) &&
        w->widget_serial == pango_context_get_serial(gtk_widget_get_pango_context(w->canvas));
}

unsigned long long marki_text_epoch(void *window, void *drawing) {
    if (!drawing && layout_current(window)) return ((Kit *)window)->measure_epoch;
    // Pre-layout visits must not advance the draw-time raster version and vice versa.
    static GPrivate cairo_environment = G_PRIVATE_INIT(free_text_environment);
    static GPrivate pango_environment = G_PRIVATE_INIT(free_text_environment);
    GPrivate *environment = drawing ? &cairo_environment : &pango_environment;
    TextEnvironment *last = g_private_get(environment);
    if (!last) {
        last = g_new0(TextEnvironment, 1);
        g_weak_ref_init(&last->source, NULL);
        last->options = cairo_font_options_create();
        last->next = cairo_font_options_create();
        last->overrides = cairo_font_options_create();
        g_private_set(environment, last);
    }
    GObject *source;
    guint serial;
    gboolean changed = FALSE;
    if (drawing) {
        cairo_t *cr = drawing;
        if (cairo_status(cr) != CAIRO_STATUS_SUCCESS) return 0;
        PangoFontMap *map = pango_cairo_font_map_get_default();
        if (!map) return 0;
        source = G_OBJECT(map);
        serial = pango_font_map_get_serial(map);
        PangoLanguage *language = pango_language_get_default();
        double sx, sy, dpi = pango_cairo_font_map_get_resolution(PANGO_CAIRO_FONT_MAP(map));
        cairo_matrix_t m;
        cairo_get_matrix(cr, &m);
        cairo_surface_t *target = cairo_get_target(cr);
        cairo_surface_get_device_scale(target, &sx, &sy);
        cairo_surface_get_font_options(target, last->next);
        cairo_get_font_options(cr, last->overrides);
        cairo_font_options_merge(last->next, last->overrides);
        if (cairo_font_options_status(last->next) || cairo_font_options_status(last->overrides)) return 0;
        // Translations move the line without changing its advances.
        changed = last->language != language || last->dpi != dpi || last->sx != sx || last->sy != sy ||
            last->matrix.xx != m.xx || last->matrix.xy != m.xy || last->matrix.yx != m.yx || last->matrix.yy != m.yy ||
            !cairo_font_options_equal(last->options, last->next);
        last->matrix = m;
        last->sx = sx; last->sy = sy; last->dpi = dpi; last->language = language;
        cairo_font_options_t *old = last->options;
        last->options = last->next;
        last->next = old;
    } else {
        Kit *w = window;
        if (!w || !w->canvas) return 0;
        PangoContext *context = gtk_widget_get_pango_context(w->canvas);
        source = G_OBJECT(context);
        serial = pango_context_get_serial(context);
    }
    GObject *previous = g_weak_ref_get(&last->source);
    if (previous != source || last->serial != serial || changed) {
        if (previous != source) g_weak_ref_set(&last->source, source);
        last->serial = serial;
        last->epoch++;
    }
    if (previous) g_object_unref(previous);
    return last->epoch * 2 + (drawing != NULL);
}

// One owned context per standalone window. No Cairo target, layout, text or callback is retained.
static void remember_layout(Kit *w, cairo_t *cr) {
    guint64 epoch = marki_text_epoch(NULL, cr);
    if (epoch && epoch == w->measure_epoch && layout_current(w)) return;
    g_clear_object(&w->measure);
    if (!epoch) return;
    w->measure = pango_cairo_create_context(cr);
    if (!w->measure) return;
    w->measure_epoch = epoch;
    // The context itself can report NULL when it uses the default language.
    w->measure_language = pango_language_get_default();
    PangoFontMap *map = pango_context_get_font_map(w->measure);
    w->measure_dpi = pango_cairo_font_map_get_resolution(PANGO_CAIRO_FONT_MAP(map));
    w->measure_serial = pango_context_get_serial(w->measure);
    w->widget_serial = pango_context_get_serial(gtk_widget_get_pango_context(w->canvas));
    w->measure_scale = gtk_widget_get_scale_factor(w->canvas);
}

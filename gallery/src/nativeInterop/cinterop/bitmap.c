#include "bitmap.h"
#include <stddef.h>
#include <cairo/cairo.h>

void *gallery_bitmap(int width, int height, double scale) {
    cairo_surface_t *image = cairo_image_surface_create(CAIRO_FORMAT_ARGB32, width, height);
    cairo_t *cr = cairo_create(image);
    cairo_surface_destroy(image);
    if (cairo_status(cr) != CAIRO_STATUS_SUCCESS) {
        cairo_destroy(cr);
        return NULL;
    }
    cairo_scale(cr, scale, scale);
    return cr;
}

void *gallery_context(void *bitmap) { return bitmap; }

int gallery_finish(void *bitmap, const char *path) {
    cairo_t *cr = bitmap;
    cairo_status_t status = cairo_status(cr);
    if (path && status == CAIRO_STATUS_SUCCESS)
        status = cairo_surface_write_to_png(cairo_get_target(cr), path);
    cairo_destroy(cr);
    return status == CAIRO_STATUS_SUCCESS;
}

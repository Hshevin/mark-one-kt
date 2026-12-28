// Exercise the actual private Cairo bridge on a host-owned context without opening a display.
#include <assert.h>
#include <cairo.h>
#include <stdio.h>
#include "window.h"
#include "drawing.h"

int main(void) {
    cairo_surface_t *surface = cairo_image_surface_create(CAIRO_FORMAT_ARGB32, 64, 64);
    cairo_t *cr = cairo_create(surface);
    cairo_scale(cr, 2, 2);
    cairo_move_to(cr, 3, 24);
    cairo_line_to(cr, 14, 24);
    const double triangle[] = {MARKI_MOVE_TO, 0, 0, MARKI_LINE_TO, 12, 0, MARKI_LINE_TO, 0, 12, MARKI_CLOSE_PATH};
    const int count = sizeof triangle / sizeof *triangle;
    KitImage *image = marki_image_new(2, 2, 12, 1);
    assert(image);
    image->pixels[0] = 0xff;
    marki_image_commit(image);

    marki_save(cr);
    marki_concat(cr, 1, 0, 0, 1, 5, 5);
    assert(marki_path(cr, triangle, count, 0, MARKI_PATH_FILL, 0xffff0000, 0));
    assert(marki_path(cr, triangle, count, 0, MARKI_PATH_CLIP, 0, 0));
    marki_clip(cr, 0, 0, 10, 10);
    marki_fill(cr, 0, 0, 2, 2, 0xff00ff00);
    assert(marki_draw_image(cr, image, 0, 0, 1, 1, 2, 2, 8, 8, 1, 1));
    marki_image_release(image);
    marki_restore(cr);

    double x, y;
    cairo_get_current_point(cr, &x, &y);
    assert(x == 14 && y == 24);
    cairo_line_to(cr, 26, 24);
    cairo_set_source_rgb(cr, 0, 0, 1);
    cairo_set_line_width(cr, 2);
    cairo_stroke(cr);
    assert(cairo_status(cr) == CAIRO_STATUS_SUCCESS);
    cairo_surface_flush(surface);
    const unsigned *pixels = (unsigned *)cairo_image_surface_get_data(surface);
    const int stride = cairo_image_surface_get_stride(surface) / 4;
    assert(pixels[48 * stride + 10] == 0xff0000ff);
    assert(pixels[48 * stride + 44] == 0xff0000ff);
    assert(pixels[16 * stride + 16] == 0xff0000ff);
    assert(pixels[28 * stride + 28] == 0);
    cairo_destroy(cr);
    cairo_surface_destroy(surface);
    puts("Host Cairo path, transform and pixels preserved");
    return 0;
}

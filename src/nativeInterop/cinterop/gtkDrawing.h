#pragma once
#include "drawing.h"
#include <glib/gstdio.h>

static cairo_user_data_key_t pixel_owner;

KitImage *marki_image_new(int width, int height, int row_bytes, int opaque) {
    if (width < 1 || width > 32767 || height < 1 || height > 32767 || row_bytes % 4 != 0 ||
        row_bytes < width * 4 || row_bytes > 536870912 / height) return NULL;
    guchar *pixels = g_try_malloc0_n(height, row_bytes);
    if (!pixels) return NULL;
    cairo_surface_t *surface = cairo_image_surface_create_for_data(pixels,
        opaque ? CAIRO_FORMAT_RGB24 : CAIRO_FORMAT_ARGB32, width, height, row_bytes);
    if (cairo_surface_status(surface) != CAIRO_STATUS_SUCCESS ||
        cairo_surface_set_user_data(surface, &pixel_owner, pixels, g_free) != CAIRO_STATUS_SUCCESS) {
        cairo_surface_destroy(surface);
        g_free(pixels);
        return NULL;
    }
    KitImage *image = g_try_new(KitImage, 1);
    if (!image) {
        cairo_surface_destroy(surface);
        return NULL;
    }
    cairo_surface_flush(surface);
    *image = (KitImage){width, height, row_bytes / 4, opaque, (int *)pixels, surface};
    return image;
}

void marki_image_commit(KitImage *image) { cairo_surface_mark_dirty(image->surface); }

void marki_image_release(KitImage *image) {
    cairo_surface_destroy(image->surface);
    g_free(image);
}

typedef struct {
    int side, pixels;
    gboolean rejected;
} ImageLimit;

// GdkPixbuf announces dimensions before allocating the output. Stop an oversized stream.
static void image_size(GdkPixbufLoader *loader, int w, int h, gpointer data) {
    ImageLimit *limit = data;
    if (w <= 0 || h <= 0 || w > limit->side || h > limit->side || w > limit->pixels / h) {
        limit->rejected = TRUE;
        gdk_pixbuf_loader_set_size(loader, 1, 1);
    }
}

KitImage *marki_image_decode(const char *path, const void *bytes, int count, int max_side, int max_pixels) {
    return marki_image_decode_limited(path, bytes, count, max_side, max_pixels, NULL);
}

KitImage *marki_image_decode_limited(const char *path, const void *bytes, int count, int max_side, int max_pixels,
                                     int *too_large) {
    if (too_large) *too_large = 0;
    if (max_side < 1 || max_side > 32767 || max_pixels < 1 || max_pixels > 134217728 ||
        (!path && (!bytes || count < 1))) return NULL;
    FILE *stream = path ? g_fopen(path, "rb") : NULL;
    if (path && !stream) return NULL;
    // Minimal/headless installs may lack the shared MIME database. Select the built-in
    // PNG and JPEG loaders from the header without trusting the filename extension.
    guchar header[8];
    const guchar *start = stream ? header : bytes;
    const size_t length = stream ? fread(header, 1, sizeof header, stream) : (size_t)count;
    const char *type = NULL;
    if (length >= 8 && !memcmp(start, "\x89PNG\r\n\x1a\n", 8)) type = "png";
    if (length >= 3 && start[0] == 0xff && start[1] == 0xd8 && start[2] == 0xff) type = "jpeg";
    GdkPixbufLoader *loader = type ? gdk_pixbuf_loader_new_with_type(type, NULL) : gdk_pixbuf_loader_new();
    if (!loader) {
        if (stream) fclose(stream);
        return NULL;
    }
    ImageLimit limit = {max_side, max_pixels, FALSE};
    g_signal_connect(loader, "size-prepared", G_CALLBACK(image_size), &limit);
    gboolean ok = length && gdk_pixbuf_loader_write(loader, start, length, NULL);
    if (stream) {
        guchar buffer[16384];
        size_t n;
        while (ok && !limit.rejected && (n = fread(buffer, 1, sizeof buffer, stream)) != 0)
            ok = gdk_pixbuf_loader_write(loader, buffer, n, NULL);
        ok = ok && !ferror(stream);
        fclose(stream);
    }
    ok = gdk_pixbuf_loader_close(loader, NULL) && ok && !limit.rejected;
    if (too_large && limit.rejected) *too_large = 1;
    GdkPixbuf *buf = ok ? gdk_pixbuf_loader_get_pixbuf(loader) : NULL;
    KitImage *image = NULL;
    if (buf) {
        int w = gdk_pixbuf_get_width(buf), h = gdk_pixbuf_get_height(buf);
        if (w > 0 && h > 0 && w <= max_side && h <= max_side && w <= max_pixels / h)
            image = marki_image_new(w, h, w * 4, 0);
        if (image) {
            // Avoid a third full-size surface for the Cairo conversion. Pixbuf is straight RGB(A).
            const int n = gdk_pixbuf_get_n_channels(buf);
            const int pitch = gdk_pixbuf_get_rowstride(buf);
            const guchar *pixels = gdk_pixbuf_read_pixels(buf);
            if (!pixels || (n != 3 && n != 4) || pitch < w * n || gdk_pixbuf_get_bits_per_sample(buf) != 8) {
                marki_image_release(image);
                image = NULL;
            } else {
                for (int y = 0; y < h; ++y) {
                    const guchar *src = pixels + (size_t)y * pitch;
                    int *dst = image->pixels + y * image->stride;
                    for (int x = 0; x < w; ++x, src += n) {
                        unsigned a = n == 4 ? src[3] : 255;
                        dst[x] = (int)((a << 24) | (((src[0] * a + 127) / 255) << 16) |
                            (((src[1] * a + 127) / 255) << 8) | ((src[2] * a + 127) / 255));
                    }
                }
                marki_image_commit(image);
            }
        }
    }
    g_object_unref(loader);
    return image;
}

int marki_image_png(KitImage *image, const char *path) {
    return cairo_surface_write_to_png(image->surface, path) == CAIRO_STATUS_SUCCESS;
}

void *marki_bitmap_begin(KitImage *image, double scale, int x, int y, int w, int h, int preserve) {
    (void)preserve;
    cairo_t *cr = cairo_create(image->surface);
    cairo_rectangle(cr, x, y, w, h);
    cairo_clip(cr);
    cairo_scale(cr, scale, scale);
    if (cairo_status(cr) == CAIRO_STATUS_SUCCESS) return cr;
    cairo_destroy(cr);
    return NULL;
}

int marki_bitmap_end(void *canvas, KitImage *image, int keep) {
    cairo_status_t status = cairo_status(canvas);
    cairo_destroy(canvas);
    if (keep) cairo_surface_flush(image->surface);
    return status == CAIRO_STATUS_SUCCESS && cairo_surface_status(image->surface) == CAIRO_STATUS_SUCCESS;
}

int marki_draw_image(void *canvas, KitImage *image, double sx, double sy, double sw, double sh,
                     double x, double y, double w, double h, double opacity, int nearest) {
    cairo_t *cr = canvas;
    // Clamp the filter to the chosen source pixels, including when scaling an atlas cell.
    double left = floor(sx), top = floor(sy);
    cairo_surface_t *crop = cairo_surface_create_for_rectangle(image->surface, left, top,
        ceil(sx + sw) - left, ceil(sy + sh) - top);
    cairo_save(cr);
    cairo_path_t *pending = borrow_path(cr);
    cairo_rectangle(cr, x, y, w, h);
    cairo_clip(cr);
    cairo_translate(cr, x, y);
    cairo_scale(cr, w / sw, h / sh);
    cairo_set_source_surface(cr, crop, left - sx, top - sy);
    cairo_pattern_t *pattern = cairo_get_source(cr);
    cairo_pattern_set_extend(pattern, CAIRO_EXTEND_PAD);
    cairo_pattern_set_filter(pattern, nearest ? CAIRO_FILTER_NEAREST : CAIRO_FILTER_BILINEAR);
    cairo_paint_with_alpha(cr, opacity);
    cairo_restore(cr);
    cairo_surface_destroy(crop);
    return_path(cr, pending);
    return cairo_status(cr) == CAIRO_STATUS_SUCCESS;
}

int marki_gradient(void *canvas, double x, double y, double w, double h,
                   double x0, double y0, double x1, double y1, double radius,
                   const double *stops, const double *rgba, int count) {
    cairo_t *cr = canvas;
    cairo_pattern_t *paint = radius > 0 ? cairo_pattern_create_radial(x0, y0, 0, x0, y0, radius)
                                        : cairo_pattern_create_linear(x0, y0, x1, y1);
    cairo_pattern_set_extend(paint, CAIRO_EXTEND_PAD);
    for (int i = 0; i < count; ++i, rgba += 4)
        cairo_pattern_add_color_stop_rgba(paint, stops[i], rgba[0], rgba[1], rgba[2], rgba[3]);
    gboolean ok = cairo_pattern_status(paint) == CAIRO_STATUS_SUCCESS;
    if (ok) {
        cairo_path_t *pending = borrow_path(cr);
        cairo_save(cr);
        cairo_rectangle(cr, x, y, w, h);
        cairo_set_source(cr, paint);
        cairo_fill(cr);
        cairo_restore(cr);
        return_path(cr, pending);
    }
    cairo_pattern_destroy(paint);
    return ok && cairo_status(cr) == CAIRO_STATUS_SUCCESS;
}

void marki_concat(void *canvas, double a, double b, double c, double d, double tx, double ty) {
    cairo_matrix_t matrix = {a, b, c, d, tx, ty};
    cairo_transform(canvas, &matrix);
}

int marki_path(void *canvas, const double *commands, int count, int even_odd, int mode, int argb, double width) {
    cairo_t *cr = canvas;
    cairo_path_t *pending = borrow_path(cr);
    for (int i = 0; i < count;) {
        int op = (int)commands[i++];
        const double *p = commands + i;
        switch (op) {
            case MARKI_MOVE_TO: cairo_move_to(cr, p[0], p[1]); i += 2; break;
            case MARKI_LINE_TO: cairo_line_to(cr, p[0], p[1]); i += 2; break;
            case MARKI_CUBIC_TO: cairo_curve_to(cr, p[0], p[1], p[2], p[3], p[4], p[5]); i += 6; break;
            case MARKI_CLOSE_PATH: cairo_close_path(cr); break;
            default:
                cairo_new_path(cr);
                return_path(cr, pending);
                return 0;
        }
    }
    cairo_fill_rule_t old = cairo_get_fill_rule(cr);
    cairo_set_fill_rule(cr, even_odd ? CAIRO_FILL_RULE_EVEN_ODD : CAIRO_FILL_RULE_WINDING);
    if (mode == MARKI_PATH_CLIP) {
        cairo_clip(cr);
    } else {
        cairo_save(cr);
        color(cr, argb);
        if (mode == MARKI_PATH_STROKE) {
            cairo_set_line_width(cr, width);
            cairo_set_line_cap(cr, CAIRO_LINE_CAP_ROUND);
            cairo_set_line_join(cr, CAIRO_LINE_JOIN_ROUND);
            cairo_stroke(cr);
        } else cairo_fill(cr);
        cairo_restore(cr);
    }
    cairo_set_fill_rule(cr, old);
    return_path(cr, pending);
    return cairo_status(cr) == CAIRO_STATUS_SUCCESS;
}

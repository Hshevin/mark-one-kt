#pragma once

#ifdef __cplusplus
extern "C" {
#endif

// Private drawing bridge. Rows are top-down premultiplied ARGB, stride is in pixels.
typedef struct {
    int width, height, stride, opaque;
    int *pixels;
    void *surface;
} KitImage;

KitImage *marki_image_new(int width, int height, int row_bytes, int opaque);
void marki_image_commit(KitImage *image);
KitImage *marki_image_decode(const char *path, const void *bytes, int count, int max_side, int max_pixels);
KitImage *marki_image_decode_limited(const char *path, const void *bytes, int count, int max_side, int max_pixels,
                                     int *too_large);
void marki_image_release(KitImage *image);
int marki_image_png(KitImage *image, const char *path);
void *marki_bitmap_begin(KitImage *image, double scale, int x, int y, int w, int h, int preserve);
int marki_bitmap_end(void *canvas, KitImage *image, int keep);

int marki_draw_image(void *canvas, KitImage *image, double sx, double sy, double sw, double sh,
                     double x, double y, double w, double h, double opacity, int nearest);
// Radius zero is a linear axis. Positive radii use a common center at x0,y0.
int marki_gradient(void *canvas, double x, double y, double w, double h,
                   double x0, double y0, double x1, double y1, double radius,
                   const double *stops, const double *rgba, int count);
void marki_concat(void *canvas, double a, double b, double c, double d, double tx, double ty);

// VectorPath packs one opcode followed by zero, two or six coordinates.
#define MARKI_MOVE_TO 0
#define MARKI_LINE_TO 1
#define MARKI_CUBIC_TO 2
#define MARKI_CLOSE_PATH 3
#define MARKI_PATH_FILL 0
#define MARKI_PATH_STROKE 1
#define MARKI_PATH_CLIP 2
int marki_path(void *canvas, const double *commands, int count, int even_odd, int mode, int argb, double width);

#ifdef __cplusplus
}
#endif

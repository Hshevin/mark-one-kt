#pragma once

#ifdef __cplusplus
extern "C" {
#endif

#define KIT_PRESS 1
#define KIT_MOVE 2
#define KIT_RELEASE 3
#define KIT_CANCEL 4
#define KIT_WHEEL 5
#define KIT_CTRL 1
#define KIT_SHIFT 2
#define KIT_ALT 4
#define KIT_KEY_UP 8
#define KIT_MIDDLE 16
#define KIT_DOUBLE 32
#define KIT_STEPS 64
#define KIT_CLOSE 1
#define KIT_QUIT 2
#define KIT_SESSION_END 3

// Local position, scroll delta (logical units or KIT_STEPS), and modifiers.
typedef void (*KitPointer)(void *owner, int kind, double x, double y, double dx, double dy, int flags);

typedef struct {
    void *owner;
    void (*paint)(void *, void *, double, double, double, int);
    KitPointer pointer;
    int (*key)(void *, const char *, int);
    void (*blur)(void *);
    void (*change)(void *, int, const char *);
    int (*allow)(void *, int);
} KitEvents;

void *kit_create(const KitEvents *events, const char *id, const char *title,
                 int width, int height, int min_width, int min_height);
void kit_run(void *window);
void kit_destroy(void *window);
void kit_close(void *window);
void kit_invalidate(void *window);
int kit_edit(void *window, int token, const char *label, const char *value, int multiline, int select_all);
void kit_place(void *window, double x, double y, double w, double h, int background, int foreground);
char *kit_end_edit(void *window);
int kit_copy(void *window, const char *value);
char *kit_paste(void *window);
char *kit_choose(void *window, const char *title);
int kit_confirm(void *window, const char *message, const char *accept, const char *cancel);
void kit_dispose(char *value);

void kit_save(void *canvas);
void kit_restore(void *canvas);
void kit_translate(void *canvas, double x, double y);
void kit_clip(void *canvas, double x, double y, double w, double h);
void kit_fill(void *canvas, double x, double y, double w, double h, int argb);
void kit_circle(void *canvas, double x, double y, double radius, int argb);
void kit_text(void *canvas, double x, double y, double w, double h, const char *words,
              double size, int argb, int strong, int center);

#ifdef __cplusplus
}
#endif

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

// Values are shared with Role and Act. Calls into the owner run on the UI thread.
#define KIT_ROLE_BUTTON 1
#define KIT_ROLE_ITEM 2
#define KIT_ROLE_DRAG_HANDLE 3
#define KIT_ROLE_TEXT 4
#define KIT_ROLE_FIELD 5
#define KIT_ROLE_MENU 6
#define KIT_ROLE_MENU_ITEM 7
#define KIT_ROLE_LIST 8
#define KIT_ROLE_SCROLL_BAR 9
#define KIT_ROLE_GROUP 10
#define KIT_ROLE_STATUS 11
#define KIT_ROLE_CHECK_BOX 12
#define KIT_ACT_ENABLE 0
#define KIT_ACT_PRESS 1
#define KIT_ACT_FOCUS 2
#define KIT_ACT_SET_TEXT 3
#define KIT_ACT_INCREMENT 4
#define KIT_ACT_DECREMENT 5
#define KIT_ACT_REVEAL 6
#define KIT_ACT_DISMISS 7
#define KIT_ACT_SET_VALUE 8
#define KIT_CAN(node, act) (((node)->actions & (1 << (act))) != 0)

typedef struct {
    long long serial, parent; // 0 is the native view.
    const char *name, *value, *hint; // Borrowed UTF-8, value can be null. No password contents.
    int role, actions, enabled, selected, focused, offscreen;
    int read_only, password, multiline, native_editor;
    int index, count; // Zero-based position or -1 when absent.
    double x, y, w, h; // Clipped logical coordinates local to this view.
    double minimum, maximum, current, step;
} KitAccessNode;

typedef int (*KitAccessAction)(void *owner, long long serial, int action, const char *value);
// The first query requests KIT_ACT_ENABLE. Binding null disconnects all outstanding providers.
void kit_access_bind(void *window, void *owner, KitAccessAction callback);
void kit_access_update(void *window, const KitAccessNode *nodes, int count, long long focus);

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
int kit_composing(void *window);
int kit_edit(void *window, int token, const char *label, const char *value, int multiline, int select_all,
             int read_only, int password);
void kit_place(void *window, double x, double y, double w, double h, int background, int foreground);
char *kit_end_edit(void *window);
int kit_copy(void *window, const char *value);
char *kit_paste(void *window);
char *kit_choose(void *window, const char *title, int directory);
int kit_confirm(void *window, const char *message, const char *accept, const char *cancel);
void kit_dispose(char *value);

void kit_save(void *canvas);
void kit_restore(void *canvas);
void kit_translate(void *canvas, double x, double y);
void kit_clip(void *canvas, double x, double y, double w, double h);
void kit_fill(void *canvas, double x, double y, double w, double h, int argb);
void kit_circle(void *canvas, double x, double y, double radius, int argb);
void kit_curve(void *canvas, double x, double y, double cx, double cy, double dx, double dy,
               double ex, double ey, double width, int argb);
double kit_label_width(void *canvas, const char *text, double size, int strong);
void kit_text(void *canvas, double x, double y, double w, double h, const char *words,
              double size, int argb, int strong, int center, int fixed);

#ifdef __cplusplus
}
#endif

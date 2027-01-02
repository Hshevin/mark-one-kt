#pragma once

#ifdef __cplusplus
extern "C" {
#endif

#define MARKI_PRESS 1
#define MARKI_MOVE 2
#define MARKI_RELEASE 3
#define MARKI_CANCEL 4
#define MARKI_WHEEL 5
#define MARKI_CURSOR 6
#define MARKI_LEAVE 7
#define MARKI_CTRL 1
#define MARKI_SHIFT 2
#define MARKI_ALT 4
#define MARKI_KEY_UP 8
#define MARKI_MIDDLE 16
#define MARKI_DOUBLE 32
#define MARKI_STEPS 64
#define MARKI_CLOSE 1
#define MARKI_QUIT 2
#define MARKI_SESSION_END 3

// Values are shared with Role and Act. Calls into the owner run on the UI thread.
#define MARKI_ROLE_BUTTON 1
#define MARKI_ROLE_ITEM 2
#define MARKI_ROLE_DRAG_HANDLE 3
#define MARKI_ROLE_TEXT 4
#define MARKI_ROLE_FIELD 5
#define MARKI_ROLE_MENU 6
#define MARKI_ROLE_MENU_ITEM 7
#define MARKI_ROLE_LIST 8
#define MARKI_ROLE_SCROLL_BAR 9
#define MARKI_ROLE_GROUP 10
#define MARKI_ROLE_STATUS 11
#define MARKI_ROLE_CHECK_BOX 12
#define MARKI_ROLE_SPLITTER 13
// Range-bearing drag handle. Keep the public Kotlin Role enum exhaustive for existing clients.
#define MARKI_ROLE_SLIDER 14
// Range-bearing status. Equal bounds mean indeterminate, with no numeric interface.
#define MARKI_ROLE_PROGRESS 15
#define MARKI_HORIZONTAL 1
#define MARKI_VERTICAL 2
#define MARKI_ACT_ENABLE 0
#define MARKI_ACT_PRESS 1
#define MARKI_ACT_FOCUS 2
#define MARKI_ACT_SET_TEXT 3
#define MARKI_ACT_INCREMENT 4
#define MARKI_ACT_DECREMENT 5
#define MARKI_ACT_REVEAL 6
#define MARKI_ACT_DISMISS 7
#define MARKI_ACT_SET_VALUE 8
#define MARKI_CAN(node, act) (((node)->actions & (1 << (act))) != 0)

typedef struct {
    long long serial, parent; // 0 is the native view.
    const char *name, *value, *hint; // Borrowed UTF-8, value can be null. No password contents.
    int role, actions, enabled, selected, focused, offscreen;
    int read_only, password, multiline, native_editor;
    int orientation; // MARKI_HORIZONTAL or MARKI_VERTICAL for ranges, zero otherwise.
    int index, count; // Zero-based position or -1 when absent.
    double x, y, w, h; // Clipped logical coordinates local to this view.
    double minimum, maximum, current, step;
} KitAccessNode;

typedef int (*KitAccessAction)(void *owner, long long serial, int action, const char *value);
// The first query requests MARKI_ACT_ENABLE. Binding null disconnects all outstanding providers.
void marki_access_bind(void *window, void *owner, KitAccessAction callback);
void marki_access_update(void *window, const KitAccessNode *nodes, int count, long long focus);

// Local position, scroll delta (logical units or MARKI_STEPS), and modifiers.
typedef void (*KitPointer)(void *owner, int kind, double x, double y, double dx, double dy, int flags);

// MARKI_HORIZONTAL / MARKI_VERTICAL name the motion axis. Zero restores normal client handling.
void marki_resize_cursor(void *window, int axis);

// Optional, synchronous and independent of capture. Uses the existing event owner.
typedef int (*KitContext)(void *owner, double x, double y);
void marki_context_bind(void *window, KitContext callback);

// Standalone windows opt in separately. Local UTF-8 paths are borrowed only for this call.
typedef int (*KitOpenFiles)(void *owner, const char *const *paths, int count, double x, double y);
void marki_files_bind(void *window, KitOpenFiles callback);

typedef struct {
    void *owner;
    void (*paint)(void *, void *, double, double, double, int);
    KitPointer pointer;
    int (*key)(void *, const char *, int);
    void (*blur)(void *);
    void (*change)(void *, int, const char *);
    int (*allow)(void *, int);
} KitEvents;

void *marki_create(const KitEvents *events, const char *id, const char *title,
                 int width, int height, int min_width, int min_height);
// Optional desktop services. Origins are native desktop coordinates. Client sizes are
// logical, screen work areas are native units. No new callbacks in the KitEvents ABI.
typedef struct {
    double x, y, width, height, units;
    int visible, order;
} KitDesktopFrame;
int marki_desktop_frame(void *window, KitDesktopFrame *out);
int marki_desktop_screen(void *window, double x, double y, KitDesktopFrame *out);
int marki_desktop_place(void *window, double x, double y, double width, double height);
void marki_desktop_show(void *parent, void *child, int visible, void (*closed)(void *owner));
void marki_desktop_activate(void *window);

void marki_run(void *window);
void marki_destroy(void *window);
void marki_run_window(void *window, int visible);
void marki_close(void *window, int reason);
void marki_hide(void *window);
int marki_window_focused(void *window);
void marki_window_restore(void *window, int activate);
void marki_invalidate(void *window);
// View-local logical units. A zero result requires a complete draw, including after target loss.
void marki_invalidate_area(void *window, double x, double y, double w, double h);
// -1 is unwritable, 0 requires a full frame, 1 is one writable rectangle, 2 may contain holes.
int marki_paint_area(void *canvas, double *xywh);
// Native child planes are kept separate from EDIT and the borrowed paint context.
void *marki_child_open(void *window, void *hwnd);
void *marki_child_parent(void *plane);
int marki_child_win32(void);
int marki_child_focused(void *plane);
void marki_child_return_focus(void *plane);
void marki_child_place(void *plane, double x, double y, double w, double h,
                       double left, double top, double right, double bottom, double density);
void marki_child_visible(void *plane, int visible);
void marki_child_close(void *plane);
int marki_composing(void *window);
int marki_edit(void *window, int token, const char *label, const char *value, int multiline, int select_all,
             int read_only, int password);
void marki_place(void *window, double x, double y, double w, double h, int background, int foreground);
void marki_editor_label(void *window, const char *label);
// A Kit is private to standalone hosts. Panel implementations only borrow the native parent.
void *marki_dialog_parent(void *window);
void *marki_dialog_watch(void *parent, void *owner, void (*closed)(void *));
void marki_dialog_unwatch(void *watch);
// Page and count are 1-based. Zero from either callback cancels the operation.
typedef int (*KitPaginate)(void *owner, double width, double height, double x, double y, double w, double h);
typedef int (*KitPrintPage)(void *owner, void *context, int page);
// A non-null output is reserved for isolated file verification. Never opens a printer.
int marki_print(void *window, void *owner, const char *title, int paper, int landscape, KitPaginate paginate,
                KitPrintPage draw, int (*active)(void *), const char *progress, const char *cancel,
                const char *output, char **error);
void marki_title(void *window, const char *title);
char *marki_languages(void);
void marki_show_editor(void *window, int visible);
void marki_select_all(void *window);
char *marki_end_edit(void *window);
int marki_copy(void *window, const char *value);
char *marki_paste(void *window);
typedef struct {
    const char *name, *pattern, *extension;
} KitSaveType;
char *marki_choose_save(void *window, const char *title, const char *name, const KitSaveType *types, int count,
                        int initial, const char *directory, int *selected_type,
                        const char *cancel, const char *save, const char *overwrite, const char *replace);
// Null on cancellation or failure. Release the entire null-terminated UTF-8 list once.
char **marki_choose(void *window, const char *title, int directory, int multiple, const char *cancel, const char *open);
void marki_dispose_paths(char **paths);
int marki_confirm(void *window, const char *message, const char *accept, const char *cancel);
void marki_dispose(char *value);

void marki_save(void *canvas);
void marki_restore(void *canvas);
void marki_translate(void *canvas, double x, double y);
void marki_clip(void *canvas, double x, double y, double w, double h);
void marki_fill(void *canvas, double x, double y, double w, double h, int argb);
void marki_circle(void *canvas, double x, double y, double radius, int argb);
void marki_curve(void *canvas, double x, double y, double cx, double cy, double dx, double dy,
               double ex, double ey, double width, int argb);
// Thread-local font revision for this context. Zero means input must be measured directly.
unsigned long long marki_text_epoch(void *window, void *drawing);
// Font bits preserve the original upright (0) and bold (1) C calls.
#define MARKI_FONT_BOLD 1
#define MARKI_FONT_ITALIC 2
// Exactly one of window (pre-paint input) or canvas (drawing) is supplied. Negative on failure.
double marki_measure(void *window, void *canvas, const char *text, double size, int face, int fixed);
void marki_text(void *canvas, double x, double y, double w, double h, const char *words,
              double size, int argb, int face, int center, int fixed);

#ifdef __cplusplus
}
#endif

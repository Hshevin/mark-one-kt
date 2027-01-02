#include "window.h"
#include "gtkView.h"
#include <marki/gtk-host.h>
#include <math.h>

unsigned marki_gtk_schedule(unsigned milliseconds, void *data, int (*run)(void *), void (*dispose)(void *)) {
    // g_main_context_invoke can run synchronously, even on the submitting worker.
    return g_timeout_add_full(G_PRIORITY_DEFAULT, milliseconds, run, data, dispose);
}

void marki_gtk_cancel(unsigned source) { g_source_remove(source); }
int marki_gtk_iteration(void) { return g_main_context_iteration(NULL, FALSE); }

typedef struct {
    KitEvents events;
    KitContext context;
    KitOpenFiles files;
    void (*child_closed)(void *);
    gboolean hosted, select_all, read_only, painted_since_map;
    KitGtkClick last;
    GtkWidget *window, *overlay, *canvas, *field, *editor;
    GdkRectangle bounds;
    gboolean has_position;
    gint saved_x, saved_y;
    GtkCssProvider *style;
    GdkCursor *previous_cursor, *resize_cursor;
    PangoContext *measure;
    PangoLanguage *measure_language;
    double measure_dpi;
    guint64 measure_epoch;
    guint measure_serial, widget_serial;
    int measure_scale;
    int token, composing, running, placed, ending, deferred;
    int background, foreground;
} Kit;

#include "gtkAccess.h"
void *marki_dialog_parent(void *window) { return ((Kit *)window)->window; }

void *marki_gtk_toplevel(void *widget) {
    GtkWidget *root = gtk_widget_get_toplevel(GTK_WIDGET(widget));
    return GTK_IS_WINDOW(root) && !gtk_widget_in_destruction(root) ? root : NULL;
}

typedef struct {
    GtkWidget *parent;
    gulong signal;
    void *owner;
    void (*closed)(void *);
} GtkDialogWatch;

static void dialog_parent_destroyed(GtkWidget *parent, gpointer data) {
    (void)parent;
    GtkDialogWatch *watch = data;
    watch->closed(watch->owner);
}

void *marki_dialog_watch(void *parent, void *owner, void (*closed)(void *)) {
    if (marki_gtk_toplevel(parent) != parent) return NULL;
    GtkDialogWatch *watch = g_new0(GtkDialogWatch, 1);
    watch->parent = parent;
    watch->owner = owner;
    watch->closed = closed;
    watch->signal = g_signal_connect(parent, "destroy", G_CALLBACK(dialog_parent_destroyed), watch);
    return watch;
}

void marki_dialog_unwatch(void *monitor) {
    GtkDialogWatch *watch = monitor;
    g_signal_handler_disconnect(watch->parent, watch->signal);
    g_free(watch);
}

#include "gtkPrint.h"
#include "gtkDesktop.h"
#include "gtkTool.h"
#include "gtkFrame.h"
#include "gtkTextMeasurement.h"

// GTK traverses overlay children after drawing the main canvas. A draw callback
// can detach an editor or even close its host. Track the GTK thread's draw scope
// independently of the Kit lifetime.
static unsigned draw_depth;
static void retire_widget(GtkWidget *widget);
#include "gtkChild.h"

// A mapped child can signal drawable before its ancestors have had their first
// allocation. Keep an input-triggered expose out of that interval on every remap.
static void canvas_unmapped(GtkWidget *canvas, gpointer data) {
    (void)canvas;
    ((Kit *)data)->painted_since_map = FALSE;
}

static gboolean paint(GtkWidget *canvas, cairo_t *cr, gpointer data) {
    Kit *w = data;
    cairo_save(cr);
    ++draw_depth;
    if (!w->hosted) remember_layout(w, cr);
    else if (gtk_widget_is_drawable(canvas)) w->painted_since_map = TRUE;
    w->events.paint(w->events.owner, cr, gtk_widget_get_allocated_width(canvas),
                    gtk_widget_get_allocated_height(canvas), gtk_widget_get_scale_factor(canvas),
                    marki_system_dark(gtk_widget_get_toplevel(canvas)));
    --draw_depth;
    cairo_restore(cr);
    return TRUE;
}

void marki_context_bind(void *window, KitContext callback) { ((Kit *)window)->context = callback; }

// Only text/uri-list is registered. Never ask GIO to mount or resolve a remote location.
static gboolean deliver_files(Kit *w, gchar **uris, gint x, gint y) {
    if (!w->files || !uris) return FALSE;
    GPtrArray *paths = g_ptr_array_new_with_free_func(g_free);
    for (gchar **uri = uris; *uri; ++uri) {
        gchar *host = NULL;
        gchar *name = g_filename_from_uri(*uri, &host, NULL);
        if (name && g_path_is_absolute(name) && !g_str_has_prefix(name, "//") &&
            (!host || !*host || g_ascii_strcasecmp(host, "localhost") == 0)) {
            gchar *path = g_filename_to_utf8(name, -1, NULL, NULL, NULL);
            if (path) g_ptr_array_add(paths, path);
        }
        g_free(name);
        g_free(host);
    }
    gboolean accepted = paths->len && w->files(w->events.owner, (const char *const *)paths->pdata, paths->len, x, y);
    // The callback can close the window and release its owner.
    g_ptr_array_unref(paths);
    return accepted;
}

static gboolean drop_files(GtkWidget *widget, GdkDragContext *context, gint x, gint y, guint time, gpointer data) {
    (void)x; (void)y; (void)data;
    GdkAtom target = gtk_drag_dest_find_target(widget, context, NULL);
    if (target == GDK_NONE) return FALSE;
    gtk_drag_get_data(widget, context, target, time);
    return TRUE;
}

static void receive_files(GtkWidget *widget, GdkDragContext *context, gint x, gint y,
                          GtkSelectionData *selection, guint info, guint time, gpointer data) {
    (void)widget; (void)info;
    g_object_ref(context);
    gchar **uris = gtk_selection_data_get_uris(selection);
    gboolean accepted = deliver_files(data, uris, x, y);
    g_strfreev(uris);
    gtk_drag_finish(context, accepted, FALSE, time);
    g_object_unref(context);
}

void marki_files_bind(void *window, KitOpenFiles callback) {
    Kit *w = window;
    if (!w->window || w->hosted || !callback) return;
    w->files = callback;
    GtkTargetEntry target = { "text/uri-list", 0, 0 };
    gtk_drag_dest_set(w->window, GTK_DEST_DEFAULT_MOTION | GTK_DEST_DEFAULT_HIGHLIGHT, &target, 1, GDK_ACTION_COPY);
    g_signal_connect(w->window, "drag-drop", G_CALLBACK(drop_files), w);
    g_signal_connect(w->window, "drag-data-received", G_CALLBACK(receive_files), w);
}

// Use this drawing area's own GdkWindow. Native editors and sibling views retain their cursors.
void marki_resize_cursor(void *window, int axis) {
    Kit *w = window;
    GdkWindow *target = w->canvas ? gtk_widget_get_window(w->canvas) : NULL;
    if (!target || gdk_window_is_destroyed(target)) return;
    GdkCursor *current = gdk_window_get_cursor(target);
    if (!axis) {
        if (w->resize_cursor && current == w->resize_cursor)
            gdk_window_set_cursor(target, w->previous_cursor);
        g_clear_object(&w->resize_cursor);
        g_clear_object(&w->previous_cursor);
        return;
    }
    GdkDisplay *display = gdk_window_get_display(target);
    gboolean horizontal = axis == MARKI_HORIZONTAL;
    GdkCursor *next = gdk_cursor_new_from_name(display, horizontal ? "ew-resize" : "ns-resize");
    if (!next) next = gdk_cursor_new_for_display(display,
        horizontal ? GDK_SB_H_DOUBLE_ARROW : GDK_SB_V_DOUBLE_ARROW);
    if (!next) return;
    if (current != w->resize_cursor) g_set_object(&w->previous_cursor, current);
    g_clear_object(&w->resize_cursor);
    w->resize_cursor = next;
    gdk_window_set_cursor(target, next);
}

static gboolean pointer(GtkWidget *canvas, GdkEvent *event, gpointer data) {
    Kit *w = data;
    double x = 0, y = 0, dx = 0, dy = 0;
    GdkModifierType state = 0;
    gdk_event_get_coords(event, &x, &y);
    gdk_event_get_state(event, &state);
    int flags = (state & GDK_CONTROL_MASK ? MARKI_CTRL : 0) | (state & GDK_SHIFT_MASK ? MARKI_SHIFT : 0);
    int kind;
    switch (event->type) {
        case GDK_BUTTON_PRESS:
        case GDK_BUTTON_RELEASE: {
            guint button = event->button.button;
            if (button == GDK_BUTTON_SECONDARY && event->type == GDK_BUTTON_PRESS)
                return w->context && w->context(w->events.owner, x, y);
            if (button != 1 && button != 2) return FALSE;
            if (button == 2) flags |= MARKI_MIDDLE;
            kind = event->type == GDK_BUTTON_PRESS ? MARKI_PRESS : MARKI_RELEASE;
            if (kind == MARKI_PRESS) {
                // Surface may keep the editor until a button's matching release. If that
                // press is cancelled, subsequent typing must still reach the editor.
                if (!w->editor || !gtk_widget_is_focus(w->editor)) gtk_widget_grab_focus(canvas);
                if (marki_gtk_double_click(&w->last, canvas, &event->button)) flags |= MARKI_DOUBLE;
            }
            break;
        }
        case GDK_MOTION_NOTIFY: kind = MARKI_MOVE; break;
        case GDK_ENTER_NOTIFY: kind = MARKI_CURSOR; break;
        case GDK_LEAVE_NOTIFY: kind = MARKI_LEAVE; break;
        case GDK_GRAB_BROKEN: kind = MARKI_CANCEL; break;
        case GDK_SCROLL: {
            gboolean steps = FALSE;
            if (!marki_gtk_scroll(event, &dx, &dy, w->hosted ? NULL : &steps)) return FALSE;
            if (steps) flags |= MARKI_STEPS;
            kind = MARKI_WHEEL;
            break;
        }
        default: return FALSE;
    }
    w->events.pointer(w->events.owner, kind, x, y, dx, dy, flags);
    return TRUE;
}

static gboolean blur(GtkWidget *widget, GdkEvent *event, gpointer data) {
    (void)widget; (void)event;
    Kit *w = data;
    w->events.blur(w->events.owner);
    return FALSE;
}

static gboolean key_event(GtkWidget *widget, GdkEventKey *key, gpointer data) {
    Kit *w = data;
    // Let the native subtree handle text, IME, shortcuts and its own Tab chain.
    for (GtkWidget *focus = gtk_window_get_focus(GTK_WINDOW(widget)); focus; focus = gtk_widget_get_parent(focus)) {
        if (g_object_get_data(G_OBJECT(focus), plane_key)) return FALSE;
    }
    gboolean up = key->type == GDK_KEY_RELEASE;
    if (!up && w->composing) return FALSE;
    int ctrl = key->state & GDK_CONTROL_MASK, alt = key->state & GDK_MOD1_MASK;
    if (!up && ctrl && alt) return FALSE;
    int flags = (ctrl ? MARKI_CTRL : 0) | (alt ? MARKI_ALT : 0) | (key->state & GDK_SHIFT_MASK ? MARKI_SHIFT : 0);
    char ascii[2];
    const char *name = marki_gtk_key_name(key->keyval, ascii);
    if (!name) return FALSE;
    if (up) {
        w->events.key(w->events.owner, name, flags | MARKI_KEY_UP);
        return FALSE;
    }
    if (ctrl && (g_str_equal(name, "w") || g_str_equal(name, "q"))) {
        if (w->events.allow(w->events.owner, g_str_equal(name, "q") ? MARKI_QUIT : MARKI_CLOSE)) gtk_widget_destroy(w->window);
        return TRUE;
    }
    return w->events.key(w->events.owner, name, flags);
}

static gboolean closing(GtkWidget *widget, GdkEvent *event, gpointer data) {
    (void)widget; (void)event;
    Kit *w = data;
    return !w->events.allow(w->events.owner, MARKI_CLOSE);
}

static void destroyed(GtkWidget *widget, gpointer data) {
    (void)widget;
    Kit *w = data;
    w->window = NULL;
    if (w->running) gtk_main_quit();
    if (w->child_closed) w->child_closed(w->events.owner);
}

static gboolean position(GtkOverlay *overlay, GtkWidget *child, GdkRectangle *bounds, gpointer data) {
    (void)overlay;
    NativePlane *plane = g_object_get_data(G_OBJECT(child), plane_key);
    if (plane) { *bounds = plane->clip; return TRUE; }
    Kit *w = data;
    if (child != w->field) return FALSE;
    *bounds = w->bounds;
    return TRUE;
}

static void create_view(Kit *w) {
    w->overlay = gtk_overlay_new();
    w->canvas = marki_drawing_area(w);
    gtk_widget_set_can_focus(w->canvas, TRUE);
    gtk_widget_add_events(w->canvas, GDK_BUTTON_PRESS_MASK | GDK_BUTTON_RELEASE_MASK | GDK_POINTER_MOTION_MASK |
                          GDK_ENTER_NOTIFY_MASK | GDK_LEAVE_NOTIFY_MASK | GDK_SCROLL_MASK | GDK_SMOOTH_SCROLL_MASK);
    gtk_container_add(GTK_CONTAINER(w->overlay), w->canvas);
    g_signal_connect(w->overlay, "get-child-position", G_CALLBACK(position), w);
    g_signal_connect(w->canvas, "draw", G_CALLBACK(paint), w);
    g_signal_connect(w->canvas, "event", G_CALLBACK(pointer), w);
    w->style = gtk_css_provider_new();
}

void *marki_gtk_create(void *owner, void (*draw)(void *, void *, double, double, double, int),
                     KitPointer input, void (*change)(void *, int, const char *)) {
    Kit *w = g_new0(Kit, 1);
    w->events.owner = owner;
    w->events.paint = draw;
    w->events.change = change;
    w->events.pointer = input;
    w->hosted = TRUE;
    create_view(w);
    g_signal_connect(w->canvas, "unmap", G_CALLBACK(canvas_unmapped), w);
    g_object_ref_sink(w->overlay);
    return w;
}

void *marki_gtk_widget(void *view) { return ((Kit *)view)->overlay; }

// Only the mounted GTK 3 drawing area may borrow a new native draw. Do not pump the
// event queue here: it could deliver the release before the current press is dispatched.
void marki_gtk_refresh_input(void *view) {
    Kit *w = view;
    if (!w || !w->hosted || !w->canvas || draw_depth || !gtk_widget_is_drawable(w->canvas)) return;
    if (!w->painted_since_map) {
        gtk_widget_queue_draw(w->canvas);
        return;
    }
    marki_gtk_refresh_canvas(w->canvas);
}
int marki_composing(void *view) { return ((Kit *)view)->composing; }
void marki_gtk_focus_canvas(void *view) { gtk_widget_grab_focus(((Kit *)view)->canvas); }

void *marki_create(const KitEvents *events, const char *id, const char *title, int width, int height, int min_w, int min_h) {
    g_set_prgname(id);
    if (!gtk_init_check(NULL, NULL)) return NULL;
    Kit *w = g_new0(Kit, 1);
    w->events = *events;
    w->window = gtk_window_new(GTK_WINDOW_TOPLEVEL);
    gtk_window_set_title(GTK_WINDOW(w->window), title);
    gtk_window_set_icon_name(GTK_WINDOW(w->window), id);
    gtk_window_set_default_size(GTK_WINDOW(w->window), width, height);
    gtk_widget_set_size_request(w->window, min_w, min_h);
    create_view(w);
    gtk_container_add(GTK_CONTAINER(w->window), w->overlay);
    g_signal_connect(w->window, "key-press-event", G_CALLBACK(key_event), w);
    g_signal_connect(w->window, "key-release-event", G_CALLBACK(key_event), w);
    g_signal_connect(w->window, "focus-out-event", G_CALLBACK(blur), w);
    g_signal_connect(w->window, "delete-event", G_CALLBACK(closing), w);
    g_signal_connect(w->window, "destroy", G_CALLBACK(destroyed), w);
    return w;
}

void marki_run(void *window) { marki_run_window(window, 1); }

void marki_run_window(void *window, int visible) {
    Kit *w = window;
    w->running = 1;
    if (visible) {
        gtk_widget_show_all(w->window);
        gtk_widget_grab_focus(w->canvas);
    }
    gtk_main();
    w->running = 0;
}

void marki_destroy(void *window) {
    Kit *w = window;
    marki_access_bind(w, NULL, NULL);
    if (w->hosted) {
        if (w->editor) g_free(marki_end_edit(w));
        // The parent still owns its reference until the notebook removes the page.
        if (w->canvas) {
            ((KitDrawing *)w->canvas)->host = NULL;
            g_signal_handlers_disconnect_by_data(w->canvas, w);
        }
        g_signal_handlers_disconnect_by_data(w->overlay, w);
        g_object_unref(w->overlay);
    } else if (w->window) gtk_widget_destroy(w->window);
    g_clear_object(&w->resize_cursor);
    g_clear_object(&w->previous_cursor);
    g_clear_object(&w->measure);
    g_object_unref(w->style);
    g_free(w);
}

void marki_invalidate(void *window) {
    Kit *w = window;
    if (w->canvas) gtk_widget_queue_draw(w->canvas);
}
void marki_invalidate_area(void *window, double x, double y, double width, double height) {
    GtkWidget *canvas = ((Kit *)window)->canvas;
    if (!canvas) return;
    // GTK takes logical integers even on HiDPI displays. Round both edges independently.
    const double l = MAX(0., floor(x)), t = MAX(0., floor(y));
    const double r = MIN(gtk_widget_get_allocated_width(canvas), ceil(x + width));
    const double b = MIN(gtk_widget_get_allocated_height(canvas), ceil(y + height));
    if (r > l && b > t) gtk_widget_queue_draw_area(canvas, (int)l, (int)t, (int)(r - l), (int)(b - t));
    else gtk_widget_queue_draw(canvas);
}

int marki_paint_area(void *canvas, double *xywh) {
    // GTK may merge damage from our request, an expose and other widgets. Preserve its actual clip.
    double l, t, r, b;
    cairo_clip_extents(canvas, &l, &t, &r, &b);
    if (cairo_status(canvas) != CAIRO_STATUS_SUCCESS || !(l < r && t < b) ||
        !isfinite(l) || !isfinite(t) || !isfinite(r) || !isfinite(b)) return -1;
    xywh[0] = l;
    xywh[1] = t;
    xywh[2] = r - l;
    xywh[3] = b - t;
    cairo_rectangle_list_t *parts = cairo_copy_clip_rectangle_list(canvas);
    const int rectangular = parts && parts->status == CAIRO_STATUS_SUCCESS && parts->num_rectangles == 1;
    if (parts) cairo_rectangle_list_destroy(parts);
    return rectangular ? 1 : 2;
}

void marki_close(void *window, int reason) {
    Kit *w = window;
    // gtk_window_close requires a realized window. A background launch may never map it.
    if (w->window && w->events.allow(w->events.owner, reason)) gtk_widget_destroy(w->window);
}

void marki_hide(void *window) {
    Kit *w = window;
    if (!w->window || !gtk_widget_get_visible(w->window)) return;
    w->has_position = desktop_coordinates(w);
    if (w->has_position) gtk_window_get_position(GTK_WINDOW(w->window), &w->saved_x, &w->saved_y);
    gtk_widget_hide(w->window);
}

int marki_window_focused(void *window) {
    Kit *w = window;
    return w->window && gtk_window_is_active(GTK_WINDOW(w->window));
}

void marki_window_restore(void *window, int activate) {
    Kit *w = window;
    if (!w->window) return;
    GtkWindow *top = GTK_WINDOW(w->window);
    if (!gtk_widget_get_visible(w->window)) {
        if (w->has_position) gtk_window_move(top, w->saved_x, w->saved_y);
        gtk_window_set_focus_on_map(top, activate);
        // Only show the canvas and overlay. Native children keep their own visibility.
        gtk_widget_show(w->canvas);
        gtk_widget_show(w->overlay);
        gtk_widget_show(w->window);
        gtk_widget_grab_focus(w->canvas);
        gtk_widget_queue_draw(w->window);
    }
    GdkWindow *native = gtk_widget_get_window(w->window);
    if (native && (gdk_window_get_state(native) & GDK_WINDOW_STATE_ICONIFIED)) gtk_window_deiconify(top);
    if (activate) gtk_window_present(top);
}

static char *contents(Kit *w) {
    if (GTK_IS_ENTRY(w->editor)) return g_strdup(gtk_entry_get_text(GTK_ENTRY(w->editor)));
    GtkTextBuffer *b = gtk_text_view_get_buffer(GTK_TEXT_VIEW(w->editor));
    GtkTextIter a, z;
    gtk_text_buffer_get_bounds(b, &a, &z);
    return gtk_text_buffer_get_text(b, &a, &z, TRUE);
}
static GObject *editor_source(Kit *w) {
    return GTK_IS_ENTRY(w->editor) ? G_OBJECT(w->editor) :
        G_OBJECT(gtk_text_view_get_buffer(GTK_TEXT_VIEW(w->editor)));
}

static void changed(GObject *source, gpointer data) {
    Kit *w = data;
    if (!w->editor || w->ending || source != editor_source(w)) return;
    if (w->composing) {
        // Some IMs notify the buffer before reporting the end of the preedit.
        w->deferred = 1;
        return;
    }
    char *text = contents(w);
    w->events.change(w->events.owner, w->token, text);
    g_free(text);
}

static void preedit(GtkWidget *widget, const char *text, gpointer data) {
    Kit *w = data;
    if (widget != w->editor) return;
    w->composing = text && *text;
    if (!w->composing && w->deferred) {
        w->deferred = 0;
        changed(editor_source(w), w);
    }
}

static void detached(GtkWidget *editor, gpointer data) {
    Kit *w = data;
    if (editor != w->editor) return;
    // A clipboard or IM operation may keep the old text buffer alive past the widget.
    g_signal_handlers_disconnect_by_data(editor_source(w), w);
    g_signal_handlers_disconnect_by_data(editor, w);
    w->editor = w->field = NULL;
    w->composing = w->placed = w->deferred = w->ending = 0;
}

void marki_title(void *window, const char *title) {
    Kit *w = window;
    if (w->window) gtk_window_set_title(GTK_WINDOW(w->window), title);
}

char *marki_languages(void) {
    return g_strjoinv("\n", (char **)g_get_language_names());
}

void marki_editor_label(void *window, const char *label) {
    Kit *w = window;
    GtkWidget *editor = w->editor;
    if (!editor) return;
    g_object_ref(editor);
    if (w->hosted && GTK_IS_ENTRY(editor))
        gtk_entry_set_placeholder_text(GTK_ENTRY(editor), label);
    atk_object_set_name(gtk_widget_get_accessible(editor), label);
    g_object_unref(editor);
}

int marki_edit(void *window, int token, const char *label, const char *value, int multiline, int select_all,
             int read_only, int password) {
    Kit *w = window;
    if (!w->canvas || (password && multiline)) return 0;
    w->select_all = select_all;
    w->read_only = read_only;
    w->token = token;
    if (multiline) {
        w->field = gtk_scrolled_window_new(NULL, NULL);
        gtk_scrolled_window_set_policy(GTK_SCROLLED_WINDOW(w->field), GTK_POLICY_NEVER, GTK_POLICY_AUTOMATIC);
        w->editor = gtk_text_view_new();
        gtk_text_view_set_wrap_mode(GTK_TEXT_VIEW(w->editor), GTK_WRAP_WORD_CHAR);
        gtk_text_view_set_editable(GTK_TEXT_VIEW(w->editor), !read_only);
        gtk_container_add(GTK_CONTAINER(w->field), w->editor);
        GtkTextBuffer *b = gtk_text_view_get_buffer(GTK_TEXT_VIEW(w->editor));
        gtk_text_buffer_set_text(b, value, -1);
        GtkTextIter last;
        gtk_text_buffer_get_end_iter(b, &last);
        gtk_text_buffer_place_cursor(b, &last);
    } else {
        w->field = w->editor = gtk_entry_new();
        gtk_editable_set_editable(GTK_EDITABLE(w->editor), !read_only);
        if (password) {
            gtk_entry_set_visibility(GTK_ENTRY(w->editor), FALSE);
            gtk_entry_set_input_purpose(GTK_ENTRY(w->editor), GTK_INPUT_PURPOSE_PASSWORD);
            gtk_entry_set_input_hints(GTK_ENTRY(w->editor), GTK_INPUT_HINT_NO_SPELLCHECK | GTK_INPUT_HINT_NO_EMOJI);
        }
        gtk_entry_set_text(GTK_ENTRY(w->editor), value);
        gtk_entry_set_has_frame(GTK_ENTRY(w->editor), FALSE);
        if (w->hosted) {
            gtk_entry_set_placeholder_text(GTK_ENTRY(w->editor), label);
            gtk_entry_set_width_chars(GTK_ENTRY(w->editor), 3);
        }
    }
    atk_object_set_name(gtk_widget_get_accessible(w->editor), label);
    g_signal_connect_after(editor_source(w), "changed", G_CALLBACK(changed), w);
    g_signal_connect(w->editor, "preedit-changed", G_CALLBACK(preedit), w);
    g_signal_connect(w->editor, "destroy", G_CALLBACK(detached), w);
    gtk_style_context_add_provider(gtk_widget_get_style_context(w->editor), GTK_STYLE_PROVIDER(w->style),
                                    GTK_STYLE_PROVIDER_PRIORITY_APPLICATION + (w->hosted ? 1 : 0));
    gtk_overlay_add_overlay(GTK_OVERLAY(w->overlay), w->field);
    return 1;
}

static void focus_editor(Kit *w) {
    if (GTK_IS_ENTRY(w->editor)) gtk_entry_grab_focus_without_selecting(GTK_ENTRY(w->editor));
    else gtk_widget_grab_focus(w->editor);
}

void marki_place(void *view, double x, double y, double width, double height,
               int background, int foreground) {
    Kit *w = view;
    if (!w->editor) return;
    if (!w->placed || w->foreground != foreground || w->background != background) {
        w->foreground = foreground;
        w->background = background;
        char *css = g_strdup_printf("entry,textview,textview text{color:#%06x;caret-color:#%06x;"
            "background:#%06x;font-size:14px;padding:0 4px;min-height:0;}",
            foreground & 0xffffff, foreground & 0xffffff, background & 0xffffff);
        gtk_css_provider_load_from_data(w->style, css, -1, NULL);
        g_free(css);
    }
    GdkRectangle next = {(int)round(x), (int)round(y), MAX(1, (int)round(width)), MAX(1, (int)round(height))};
    if (!w->placed || !gdk_rectangle_equal(&w->bounds, &next)) {
        w->bounds = next;
        gtk_widget_queue_resize(w->overlay);
    }
    if (w->placed) return;
    w->placed = 1;
    gtk_widget_show_all(w->field);
    focus_editor(w);
    if (w->select_all) marki_select_all(w);
    else if (GTK_IS_ENTRY(w->editor)) gtk_editable_set_position(GTK_EDITABLE(w->editor), -1);
}

void marki_select_all(void *view) {
    Kit *w = view;
    if (!w->editor || !w->placed || w->composing || !gtk_widget_get_visible(w->field)) return;
    if (GTK_IS_ENTRY(w->editor)) gtk_editable_select_region(GTK_EDITABLE(w->editor), 0, -1);
    else {
        GtkTextBuffer *buffer = gtk_text_view_get_buffer(GTK_TEXT_VIEW(w->editor));
        GtkTextIter start, end;
        gtk_text_buffer_get_bounds(buffer, &start, &end);
        gtk_text_buffer_select_range(buffer, &start, &end);
    }
}

void marki_gtk_show_editor(void *view, int visible) {
    Kit *w = view;
    if (!w->editor || !w->placed) return;
    // A modal cover hides the widget but an AT-SPI client may still hold its native reference.
    if (GTK_IS_ENTRY(w->editor)) gtk_editable_set_editable(GTK_EDITABLE(w->editor), visible && !w->read_only);
    else gtk_text_view_set_editable(GTK_TEXT_VIEW(w->editor), visible && !w->read_only);
    gtk_widget_set_visible(w->field, visible);
    if (!gtk_widget_get_mapped(w->canvas)) return;
    if (visible) focus_editor(w);
    else gtk_widget_grab_focus(w->canvas);
}

void marki_show_editor(void *window, int visible) {
    marki_gtk_show_editor(window, visible);
}

static gboolean destroy_detached_widget(gpointer widget) {
    gtk_widget_destroy(GTK_WIDGET(widget));
    return G_SOURCE_REMOVE;
}

static void retire_widget(GtkWidget *widget) {
    if (!draw_depth) {
        gtk_widget_destroy(widget);
        return;
    }
    // Detach input and ATK immediately. The idle owns no window or Kotlin pointer.
    gtk_widget_hide(widget);
    gtk_widget_set_sensitive(widget, FALSE);
    g_idle_add_full(G_PRIORITY_HIGH_IDLE, destroy_detached_widget, g_object_ref(widget), g_object_unref);
}

char *marki_end_edit(void *window) {
    Kit *w = window;
    if (!w->editor || w->ending) return NULL;
    w->ending = 1;
    GtkWidget *field = w->field;
    // Let the IM finish before reading the final buffer. Never persist raw preedit text.
    if (gtk_widget_get_mapped(w->canvas) && gtk_widget_is_focus(w->editor)) gtk_widget_grab_focus(w->canvas);
    if (GTK_IS_ENTRY(w->editor)) gtk_entry_reset_im_context(GTK_ENTRY(w->editor));
    else gtk_text_view_reset_im_context(GTK_TEXT_VIEW(w->editor));
    char *result = contents(w);
    detached(w->editor, w);
    retire_widget(field);
    return result;
}

int marki_copy(void *window, const char *value) {
    (void)window;
    GtkClipboard *board = gtk_clipboard_get(GDK_SELECTION_CLIPBOARD);
    gtk_clipboard_set_text(board, value, -1);
    return TRUE;
}
char *marki_paste(void *window) {
    (void)window;
    return gtk_clipboard_wait_for_text(gtk_clipboard_get(GDK_SELECTION_CLIPBOARD));
}

static gboolean save_matches(GtkFileFilter *filter, const char *suffix) {
    if (!filter || !suffix || !*suffix) return FALSE;
    char **patterns = g_object_get_data(G_OBJECT(filter), "marki-save-patterns");
    for (int i = 0; patterns && patterns[i]; ++i)
        if (!g_ascii_strcasecmp(suffix, patterns[i] + 2)) return TRUE;
    return FALSE;
}

// The chooser does not add a suffix on GTK 3. Resolve the selected filter before checking
// for an existing destination, both after switching types and after editing the name.
static char *save_name(GtkFileChooser *chooser, const char *name) {
    GtkFileFilter *filter = gtk_file_chooser_get_filter(chooser);
    const char *ext = filter ? g_object_get_data(G_OBJECT(filter), "marki-save-extension") : NULL;
    const char *dot = strrchr(name, '.');
    if (!ext || (dot && save_matches(filter, dot + 1))) return g_strdup(name);
    gboolean replace = dot && !dot[1];
    GSList *filters = gtk_file_chooser_list_filters(chooser);
    for (GSList *it = filters; dot && it; it = it->next)
        if (save_matches(it->data, dot + 1)) replace = TRUE;
    g_slist_free(filters);
    return replace ? g_strdup_printf("%.*s.%s", (int)(dot - name), name, ext) : g_strconcat(name, ".", ext, NULL);
}

static void save_filter_changed(GtkFileChooser *chooser, GParamSpec *property, gpointer data) {
    (void)property; (void)data;
    char *name = gtk_file_chooser_get_current_name(chooser);
    if (name && *name) {
        char *updated = save_name(chooser, name);
        if (strcmp(updated, name)) gtk_file_chooser_set_current_name(chooser, updated);
        g_free(updated);
    }
    g_free(name);
}

char *marki_choose_save(void *window, const char *title, const char *name, const KitSaveType *types, int count,
                        int initial, const char *directory, int *selected_type,
                        const char *cancel, const char *save, const char *overwrite, const char *replace) {
    GtkWindow *parent = GTK_WINDOW(window);
    GtkWidget *panel = gtk_file_chooser_dialog_new(title, parent, GTK_FILE_CHOOSER_ACTION_SAVE,
        cancel, GTK_RESPONSE_CANCEL, save, GTK_RESPONSE_ACCEPT, NULL);
    g_object_ref(panel);
    gtk_window_set_destroy_with_parent(GTK_WINDOW(panel), TRUE);
    GtkFileChooser *chooser = GTK_FILE_CHOOSER(panel);
    marki_gtk_prepare_chooser(panel);
    gtk_file_chooser_set_local_only(chooser, TRUE);
    gtk_dialog_set_default_response(GTK_DIALOG(panel), GTK_RESPONSE_ACCEPT);
    for (int i = 0; i < count; ++i) {
        GtkFileFilter *filter = gtk_file_filter_new();
        gtk_file_filter_set_name(filter, types[i].name);
        g_object_set_data(G_OBJECT(filter), "marki-save-index", GINT_TO_POINTER(i + 1));
        char **patterns = g_strsplit(types[i].pattern, ";", -1);
        for (int p = 0; patterns[p]; ++p) gtk_file_filter_add_pattern(filter, patterns[p]);
        g_object_set_data_full(G_OBJECT(filter), "marki-save-patterns", patterns, (GDestroyNotify)g_strfreev);
        g_object_set_data_full(G_OBJECT(filter), "marki-save-extension", g_strdup(types[i].extension), g_free);
        gtk_file_chooser_add_filter(chooser, filter);
        if (i == initial) gtk_file_chooser_set_filter(chooser, filter);
    }
    if (directory) gtk_file_chooser_set_current_folder(chooser, directory);
    gtk_file_chooser_set_current_name(chooser, name);
    gulong changed = g_signal_connect(chooser, "notify::filter", G_CALLBACK(save_filter_changed), NULL);
    char *path = NULL;
    while (gtk_dialog_run(GTK_DIALOG(panel)) == GTK_RESPONSE_ACCEPT) {
        char *selected = gtk_file_chooser_get_filename(chooser);
        if (!selected) break;
        char *dir = g_path_get_dirname(selected), *base = g_path_get_basename(selected);
        // Only complete a missing extension. An explicitly entered suffix and the selected
        // directory are never normalized according to the application's suggested title.
        const char *dot = strrchr(base, '.');
        char *final = dot && dot[1] ? g_strdup(base) : save_name(chooser, base);
        path = !strcmp(final, base) ? g_strdup(selected) : g_build_filename(dir, final, NULL);
        g_free(selected); g_free(dir); g_free(base); g_free(final);
        if (g_file_test(path, G_FILE_TEST_IS_DIR)) { g_free(path); path = NULL; continue; }
        if (!g_file_test(path, G_FILE_TEST_EXISTS | G_FILE_TEST_IS_SYMLINK)) break;
        GtkWidget *confirm = gtk_message_dialog_new(GTK_WINDOW(panel), GTK_DIALOG_MODAL | GTK_DIALOG_DESTROY_WITH_PARENT, GTK_MESSAGE_WARNING,
            GTK_BUTTONS_NONE, "%s", overwrite);
        g_object_ref(confirm);
        gtk_message_dialog_format_secondary_text(GTK_MESSAGE_DIALOG(confirm), "%s", path);
        gtk_dialog_add_buttons(GTK_DIALOG(confirm), cancel, GTK_RESPONSE_CANCEL, replace, GTK_RESPONSE_ACCEPT, NULL);
        gboolean accepted = gtk_dialog_run(GTK_DIALOG(confirm)) == GTK_RESPONSE_ACCEPT;
        gtk_widget_destroy(confirm);
        g_object_unref(confirm);
        if (!gtk_widget_get_visible(panel)) { g_free(path); path = NULL; break; }
        if (accepted) break;
        g_free(path);
        path = NULL;
    }
    if (path) {
        GtkFileFilter *filter = gtk_file_chooser_get_filter(chooser);
        if (filter) *selected_type = GPOINTER_TO_INT(g_object_get_data(G_OBJECT(filter), "marki-save-index")) - 1;
    }
    if (g_signal_handler_is_connected(chooser, changed)) g_signal_handler_disconnect(chooser, changed);
    gtk_widget_destroy(panel);
    g_object_unref(panel);
    return path;
}

void marki_dispose_paths(char **paths) { g_strfreev(paths); }

static char **chosen_paths(GSList *files) {
    if (!files) return NULL;
    guint count = g_slist_length(files);
    if (count > G_MAXINT) return NULL;
    char **paths = g_try_new0(char *, count + 1);
    if (!paths) return NULL;
    guint i = 0;
    for (GSList *node = files; node; node = node->next) {
        paths[i] = g_file_get_path(node->data);
        if (!paths[i] || !g_utf8_validate(paths[i], -1, NULL)) {
            marki_dispose_paths(paths);
            return NULL;
        }
        ++i;
    }
    return paths;
}

char **marki_choose(void *window, const char *title, int directory, int multiple, const char *cancel, const char *open) {
    Kit *w = window;
    GtkWidget *panel = gtk_file_chooser_dialog_new(title, GTK_WINDOW(w->window),
        directory ? GTK_FILE_CHOOSER_ACTION_SELECT_FOLDER : GTK_FILE_CHOOSER_ACTION_OPEN,
        cancel, GTK_RESPONSE_CANCEL, open, GTK_RESPONSE_ACCEPT, NULL);
    gtk_file_chooser_set_select_multiple(GTK_FILE_CHOOSER(panel), multiple);
    marki_gtk_prepare_chooser(panel);
    char **paths = NULL;
    if (gtk_dialog_run(GTK_DIALOG(panel)) == GTK_RESPONSE_ACCEPT) {
        GSList *files = gtk_file_chooser_get_files(GTK_FILE_CHOOSER(panel));
        paths = chosen_paths(files);
        g_slist_free_full(files, g_object_unref);
    }
    gtk_widget_destroy(panel);
    return paths;
}
int marki_confirm(void *window, const char *message, const char *accept, const char *cancel) {
    Kit *w = window;
    GtkWidget *panel = gtk_message_dialog_new(GTK_WINDOW(w->window), GTK_DIALOG_MODAL, GTK_MESSAGE_QUESTION,
                                              GTK_BUTTONS_NONE, "%s", message);
    gtk_dialog_add_buttons(GTK_DIALOG(panel), cancel, GTK_RESPONSE_CANCEL, accept, GTK_RESPONSE_ACCEPT, NULL);
    gtk_dialog_set_default_response(GTK_DIALOG(panel), GTK_RESPONSE_CANCEL);
    int ok = gtk_dialog_run(GTK_DIALOG(panel)) == GTK_RESPONSE_ACCEPT;
    gtk_widget_destroy(panel);
    return ok;
}
void marki_dispose(char *value) { g_free(value); }

static void color(cairo_t *cr, unsigned c) {
    cairo_set_source_rgba(cr, ((c >> 16) & 255) / 255., ((c >> 8) & 255) / 255., (c & 255) / 255., (c >> 24) / 255.);
}
// Cairo saves its graphics state but not the path under construction. Leave a borrowed
// context's unfinished path untouched, including across legacy primitives and Pango text.
static cairo_path_t *borrow_path(cairo_t *cr) {
    if (!cairo_has_current_point(cr)) return NULL;
    cairo_path_t *pending = cairo_copy_path(cr);
    cairo_new_path(cr);
    return pending;
}

static void return_path(cairo_t *cr, cairo_path_t *pending) {
    if (!pending) return;
    cairo_append_path(cr, pending);
    cairo_path_destroy(pending);
}

void marki_save(void *cr) { cairo_save(cr); }
void marki_restore(void *cr) { cairo_restore(cr); }
void marki_translate(void *cr, double x, double y) { cairo_translate(cr, x, y); }
void marki_clip(void *cr, double x, double y, double w, double h) {
    cairo_path_t *pending = borrow_path(cr);
    cairo_rectangle(cr, x, y, w, h);
    cairo_clip(cr);
    return_path(cr, pending);
}
void marki_fill(void *cr, double x, double y, double w, double h, int argb) {
    cairo_path_t *pending = borrow_path(cr);
    color(cr, argb);
    cairo_rectangle(cr, x, y, w, h);
    cairo_fill(cr);
    return_path(cr, pending);
}
void marki_circle(void *cr, double x, double y, double radius, int argb) {
    cairo_path_t *pending = borrow_path(cr);
    color(cr, argb);
    cairo_arc(cr, x, y, radius, 0, 2 * G_PI);
    cairo_fill(cr);
    return_path(cr, pending);
}
void marki_curve(void *cr, double x, double y, double cx, double cy, double dx, double dy,
               double ex, double ey, double width, int argb) {
    cairo_path_t *pending = borrow_path(cr);
    color(cr, argb);
    cairo_set_line_width(cr, width);
    cairo_set_line_cap(cr, CAIRO_LINE_CAP_ROUND);
    cairo_move_to(cr, x, y);
    cairo_curve_to(cr, cx, cy, dx, dy, ex, ey);
    cairo_stroke(cr);
    return_path(cr, pending);
}
static void text_line(PangoLayout *line, const char *words, double size, int face, int fixed) {
    PangoFontDescription *font = pango_font_description_new();
    pango_font_description_set_family(font, fixed ? "Monospace" : "Sans");
    pango_font_description_set_absolute_size(font, size * PANGO_SCALE);
    pango_font_description_set_weight(font, face & MARKI_FONT_BOLD ? PANGO_WEIGHT_BOLD : PANGO_WEIGHT_NORMAL);
    if (face & MARKI_FONT_ITALIC) pango_font_description_set_style(font, PANGO_STYLE_ITALIC);
    pango_layout_set_font_description(line, font);
    pango_font_description_free(font);
    pango_layout_set_text(line, words, -1);
    pango_layout_set_single_paragraph_mode(line, TRUE);
}

double marki_measure(void *window, void *cr, const char *words, double size, int face, int fixed) {
    Kit *w = window;
    if (!cr && (!w || !w->canvas)) return -1;
    PangoLayout *line = cr ? pango_cairo_create_layout(cr) : layout_current(w)
        ? pango_layout_new(w->measure) : gtk_widget_create_pango_layout(w->canvas, NULL);
    text_line(line, words, size, face, fixed);
    int width;
    pango_layout_get_size(line, &width, NULL);
    g_object_unref(line);
    return (double)width / PANGO_SCALE;
}
void marki_text(void *cr, double x, double y, double w, double h, const char *words, double size, int argb, int face, int center, int fixed) {
    cairo_path_t *pending = borrow_path(cr);
    PangoLayout *line = pango_cairo_create_layout(cr);
    text_line(line, words, size, face, fixed);
    pango_layout_set_width(line, (int)(w * PANGO_SCALE));
    pango_layout_set_ellipsize(line, PANGO_ELLIPSIZE_END);
    pango_layout_set_alignment(line, center ? PANGO_ALIGN_CENTER : PANGO_ALIGN_LEFT);
    int height;
    pango_layout_get_pixel_size(line, NULL, &height);
    color(cr, argb);
    cairo_move_to(cr, x, y + round((h - height) * 0.5));
    pango_cairo_show_layout(cr, line);
    g_object_unref(line);
    cairo_new_path(cr);
    return_path(cr, pending);
}

#include "gtkDrawing.h"
#include "gtkClipboard.h"

#include "window.h"
#include <gtk/gtk.h>
#include <math.h>

typedef struct {
    KitEvents events;
    GtkWidget *window, *overlay, *canvas, *field, *editor;
    GdkRectangle bounds;
    GtkCssProvider *style;
    int token, composing, running;
} Kit;

static gboolean paint(GtkWidget *canvas, cairo_t *cr, gpointer data) {
    Kit *w = data;
    GdkRGBA fg;
    gtk_style_context_get_color(gtk_widget_get_style_context(canvas), GTK_STATE_FLAG_NORMAL, &fg);
    w->events.paint(w->events.owner, cr, gtk_widget_get_allocated_width(canvas),
                    gtk_widget_get_allocated_height(canvas), gtk_widget_get_scale_factor(canvas),
                    fg.red + fg.green + fg.blue > 1.5);
    return TRUE;
}

static gboolean pointer(GtkWidget *canvas, GdkEvent *event, gpointer data) {
    Kit *w = data;
    double x = 0, y = 0;
    gdk_event_get_coords(event, &x, &y);
    int kind;
    switch (event->type) {
        case GDK_BUTTON_PRESS:
        case GDK_BUTTON_RELEASE:
            if (event->button.button != 1) return FALSE;
            if (event->type == GDK_BUTTON_PRESS) gtk_widget_grab_focus(canvas);
            kind = event->type == GDK_BUTTON_PRESS ? KIT_PRESS : KIT_RELEASE;
            break;
        case GDK_MOTION_NOTIFY: kind = KIT_MOVE; break;
        case GDK_LEAVE_NOTIFY: kind = KIT_MOVE; break;
        case GDK_GRAB_BROKEN: kind = KIT_CANCEL; break;
        case GDK_SCROLL: {
            double dx = 0, dy = 0;
            int steps = !gdk_event_get_scroll_deltas(event, &dx, &dy);
            if (steps) {
                switch (event->scroll.direction) {
                    case GDK_SCROLL_UP: dy = -1; break;
                    case GDK_SCROLL_DOWN: dy = 1; break;
                    case GDK_SCROLL_LEFT: dx = -1; break;
                    case GDK_SCROLL_RIGHT: dx = 1; break;
                    default: return FALSE;
                }
            } else {
                dx *= 32;
                dy *= 32;
            }
            w->events.wheel(w->events.owner, x, y, dx, dy, steps);
            return TRUE;
        }
        default: return FALSE;
    }
    w->events.pointer(w->events.owner, kind, x, y);
    return TRUE;
}

static gboolean blur(GtkWidget *widget, GdkEvent *event, gpointer data) {
    (void)widget; (void)event;
    Kit *w = data;
    w->events.pointer(w->events.owner, KIT_CANCEL, 0, 0);
    return FALSE;
}

static gboolean key_press(GtkWidget *widget, GdkEventKey *key, gpointer data) {
    (void)widget;
    Kit *w = data;
    if (w->composing) return FALSE;
    int ctrl = key->state & GDK_CONTROL_MASK, alt = key->state & GDK_MOD1_MASK;
    if (ctrl && alt) return FALSE;
    int flags = (ctrl ? KIT_CTRL : 0) | (alt ? KIT_ALT : 0) | (key->state & GDK_SHIFT_MASK ? KIT_SHIFT : 0);
    guint symbol = gdk_keyval_to_lower(key->keyval);
    const char *name;
    char ascii[2] = {0};
    switch (symbol) {
        case GDK_KEY_Return: case GDK_KEY_KP_Enter: name = "enter"; break;
        case GDK_KEY_Tab: case GDK_KEY_ISO_Left_Tab: name = "tab"; break;
        case GDK_KEY_Escape: name = "escape"; break;
        case GDK_KEY_Left: name = "left"; break;
        case GDK_KEY_Right: name = "right"; break;
        case GDK_KEY_Up: name = "up"; break;
        case GDK_KEY_Down: name = "down"; break;
        case GDK_KEY_Home: name = "home"; break;
        case GDK_KEY_End: name = "end"; break;
        case GDK_KEY_Page_Up: name = "pageUp"; break;
        case GDK_KEY_Page_Down: name = "pageDown"; break;
        default:
            if (symbol < 32 || symbol > 126) return FALSE;
            ascii[0] = (char)symbol; name = ascii;
    }
    if (ctrl && (symbol == 'w' || symbol == 'q')) {
        if (w->events.allow(w->events.owner, symbol == 'q' ? KIT_QUIT : KIT_CLOSE)) gtk_widget_destroy(w->window);
        return TRUE;
    }
    return w->events.key(w->events.owner, name, flags);
}

static gboolean closing(GtkWidget *widget, GdkEvent *event, gpointer data) {
    (void)widget; (void)event;
    Kit *w = data;
    return !w->events.allow(w->events.owner, KIT_CLOSE);
}

static void destroyed(GtkWidget *widget, gpointer data) {
    (void)widget;
    Kit *w = data;
    w->window = NULL;
    if (w->running) gtk_main_quit();
}

static gboolean position(GtkOverlay *overlay, GtkWidget *child, GdkRectangle *bounds, gpointer data) {
    (void)overlay;
    Kit *w = data;
    if (child != w->field) return FALSE;
    *bounds = w->bounds;
    return TRUE;
}

void *kit_create(const KitEvents *events, const char *id, const char *title, int width, int height, int min_w, int min_h) {
    g_set_prgname(id);
    if (!gtk_init_check(NULL, NULL)) return NULL;
    Kit *w = g_new0(Kit, 1);
    w->events = *events;
    w->window = gtk_window_new(GTK_WINDOW_TOPLEVEL);
    gtk_window_set_title(GTK_WINDOW(w->window), title);
    gtk_window_set_default_size(GTK_WINDOW(w->window), width, height);
    gtk_widget_set_size_request(w->window, min_w, min_h);
    w->overlay = gtk_overlay_new();
    gtk_container_add(GTK_CONTAINER(w->window), w->overlay);
    w->canvas = gtk_drawing_area_new();
    gtk_widget_set_can_focus(w->canvas, TRUE);
    gtk_widget_add_events(w->canvas, GDK_BUTTON_PRESS_MASK | GDK_BUTTON_RELEASE_MASK | GDK_POINTER_MOTION_MASK |
                          GDK_LEAVE_NOTIFY_MASK | GDK_SCROLL_MASK | GDK_SMOOTH_SCROLL_MASK);
    gtk_container_add(GTK_CONTAINER(w->overlay), w->canvas);
    g_signal_connect(w->overlay, "get-child-position", G_CALLBACK(position), w);
    g_signal_connect(w->canvas, "draw", G_CALLBACK(paint), w);
    g_signal_connect(w->canvas, "event", G_CALLBACK(pointer), w);
    g_signal_connect(w->window, "key-press-event", G_CALLBACK(key_press), w);
    g_signal_connect(w->window, "focus-out-event", G_CALLBACK(blur), w);
    g_signal_connect(w->window, "delete-event", G_CALLBACK(closing), w);
    g_signal_connect(w->window, "destroy", G_CALLBACK(destroyed), w);
    w->style = gtk_css_provider_new();
    return w;
}

void kit_run(void *window) {
    Kit *w = window;
    w->running = 1;
    gtk_widget_show_all(w->window);
    gtk_widget_grab_focus(w->canvas);
    gtk_main();
    w->running = 0;
}

void kit_destroy(void *window) {
    Kit *w = window;
    if (w->window) gtk_widget_destroy(w->window);
    g_object_unref(w->style);
    g_free(w);
}

void kit_invalidate(void *window) {
    Kit *w = window;
    if (w->window) gtk_widget_queue_draw(w->canvas);
}
void kit_close(void *window) {
    Kit *w = window;
    if (w->window) gtk_window_close(GTK_WINDOW(w->window));
}

static char *contents(Kit *w) {
    if (GTK_IS_ENTRY(w->editor)) return g_strdup(gtk_entry_get_text(GTK_ENTRY(w->editor)));
    GtkTextBuffer *b = gtk_text_view_get_buffer(GTK_TEXT_VIEW(w->editor));
    GtkTextIter a, z;
    gtk_text_buffer_get_bounds(b, &a, &z);
    return gtk_text_buffer_get_text(b, &a, &z, TRUE);
}
static void changed(GObject *source, gpointer data) {
    Kit *w = data;
    if (!w->editor || w->composing) return;
    if (GTK_IS_ENTRY(w->editor) ? source != G_OBJECT(w->editor) :
        source != G_OBJECT(gtk_text_view_get_buffer(GTK_TEXT_VIEW(w->editor)))) return;
    char *text = contents(w);
    w->events.change(w->events.owner, w->token, text);
    g_free(text);
}
static void preedit(GtkWidget *widget, const char *text, gpointer data) {
    Kit *w = data;
    if (widget == w->editor) w->composing = text && *text;
}

int kit_edit(void *window, int token, const char *label, const char *value, int multiline) {
    Kit *w = window;
    w->token = token;
    if (multiline) {
        w->field = gtk_scrolled_window_new(NULL, NULL);
        gtk_scrolled_window_set_policy(GTK_SCROLLED_WINDOW(w->field), GTK_POLICY_NEVER, GTK_POLICY_AUTOMATIC);
        w->editor = gtk_text_view_new();
        gtk_text_view_set_wrap_mode(GTK_TEXT_VIEW(w->editor), GTK_WRAP_WORD_CHAR);
        gtk_container_add(GTK_CONTAINER(w->field), w->editor);
        GtkTextBuffer *b = gtk_text_view_get_buffer(GTK_TEXT_VIEW(w->editor));
        gtk_text_buffer_set_text(b, value, -1);
        GtkTextIter last;
        gtk_text_buffer_get_end_iter(b, &last);
        gtk_text_buffer_place_cursor(b, &last);
        g_signal_connect(b, "changed", G_CALLBACK(changed), w);
    } else {
        w->field = w->editor = gtk_entry_new();
        gtk_entry_set_text(GTK_ENTRY(w->editor), value);
        gtk_entry_set_has_frame(GTK_ENTRY(w->editor), FALSE);
        g_signal_connect(w->editor, "changed", G_CALLBACK(changed), w);
    }
    atk_object_set_name(gtk_widget_get_accessible(w->editor), label);
    g_signal_connect(w->editor, "preedit-changed", G_CALLBACK(preedit), w);
    gtk_style_context_add_provider(gtk_widget_get_style_context(w->editor), GTK_STYLE_PROVIDER(w->style),
                                    GTK_STYLE_PROVIDER_PRIORITY_APPLICATION);
    gtk_overlay_add_overlay(GTK_OVERLAY(w->overlay), w->field);
    return 1;
}

void kit_place(void *window, double x, double y, double width, double height, int dark) {
    Kit *w = window;
    if (!w->editor) return;
    w->bounds = (GdkRectangle){(int)round(x), (int)round(y), MAX(1, (int)round(width)), MAX(1, (int)round(height))};
    const char *css = dark ? "*{color:white;caret-color:white;background-color:black;font-size:14px;padding:0 4px;}"
                           : "*{color:black;caret-color:black;background-color:white;font-size:14px;padding:0 4px;}";
    gtk_css_provider_load_from_data(w->style, css, -1, NULL);
    gtk_widget_queue_resize(w->overlay);
    if (!gtk_widget_get_visible(w->field)) {
        gtk_widget_show_all(w->field);
        gtk_widget_grab_focus(w->editor);
        if (GTK_IS_ENTRY(w->editor)) gtk_editable_set_position(GTK_EDITABLE(w->editor), -1);
    }
}

char *kit_end_edit(void *window) {
    Kit *w = window;
    if (!w->editor) return NULL;
    GtkWidget *field = w->field;
    gtk_widget_grab_focus(w->canvas);
    char *result = contents(w);
    w->editor = w->field = NULL;
    w->composing = 0;
    gtk_widget_destroy(field);
    return result;
}

int kit_copy(void *window, const char *value) {
    (void)window;
    GtkClipboard *board = gtk_clipboard_get(GDK_SELECTION_CLIPBOARD);
    gtk_clipboard_set_text(board, value, -1);
    return TRUE;
}
char *kit_paste(void *window) {
    (void)window;
    return gtk_clipboard_wait_for_text(gtk_clipboard_get(GDK_SELECTION_CLIPBOARD));
}
char *kit_choose(void *window, const char *title) {
    Kit *w = window;
    GtkWidget *panel = gtk_file_chooser_dialog_new(title, GTK_WINDOW(w->window), GTK_FILE_CHOOSER_ACTION_OPEN,
        "_Cancel", GTK_RESPONSE_CANCEL, "_Open", GTK_RESPONSE_ACCEPT, NULL);
    char *path = NULL;
    if (gtk_dialog_run(GTK_DIALOG(panel)) == GTK_RESPONSE_ACCEPT)
        path = gtk_file_chooser_get_filename(GTK_FILE_CHOOSER(panel));
    gtk_widget_destroy(panel);
    return path;
}
int kit_confirm(void *window, const char *message, const char *accept, const char *cancel) {
    Kit *w = window;
    GtkWidget *panel = gtk_message_dialog_new(GTK_WINDOW(w->window), GTK_DIALOG_MODAL, GTK_MESSAGE_QUESTION,
                                              GTK_BUTTONS_NONE, "%s", message);
    gtk_dialog_add_buttons(GTK_DIALOG(panel), cancel, GTK_RESPONSE_CANCEL, accept, GTK_RESPONSE_ACCEPT, NULL);
    gtk_dialog_set_default_response(GTK_DIALOG(panel), GTK_RESPONSE_CANCEL);
    int ok = gtk_dialog_run(GTK_DIALOG(panel)) == GTK_RESPONSE_ACCEPT;
    gtk_widget_destroy(panel);
    return ok;
}
void kit_dispose(char *value) { g_free(value); }

static void color(cairo_t *cr, unsigned c) {
    cairo_set_source_rgba(cr, ((c >> 16) & 255) / 255., ((c >> 8) & 255) / 255., (c & 255) / 255., (c >> 24) / 255.);
}
void kit_save(void *cr) { cairo_save(cr); }
void kit_restore(void *cr) { cairo_restore(cr); }
void kit_translate(void *cr, double x, double y) { cairo_translate(cr, x, y); }
void kit_clip(void *cr, double x, double y, double w, double h) {
    cairo_rectangle(cr, x, y, w, h);
    cairo_clip(cr);
}
void kit_fill(void *cr, double x, double y, double w, double h, int argb) {
    color(cr, argb);
    cairo_rectangle(cr, x, y, w, h);
    cairo_fill(cr);
}
void kit_circle(void *cr, double x, double y, double radius, int argb) {
    color(cr, argb);
    cairo_arc(cr, x, y, radius, 0, 2 * G_PI);
    cairo_fill(cr);
}
void kit_text(void *cr, double x, double y, double w, double h, const char *words, double size, int argb, int strong, int center) {
    PangoLayout *line = pango_cairo_create_layout(cr);
    PangoFontDescription *font = pango_font_description_new();
    pango_font_description_set_family(font, "Sans");
    pango_font_description_set_absolute_size(font, size * PANGO_SCALE);
    pango_font_description_set_weight(font, strong ? PANGO_WEIGHT_BOLD : PANGO_WEIGHT_NORMAL);
    pango_layout_set_font_description(line, font);
    pango_layout_set_width(line, (int)(w * PANGO_SCALE));
    pango_layout_set_ellipsize(line, PANGO_ELLIPSIZE_END);
    pango_layout_set_alignment(line, center ? PANGO_ALIGN_CENTER : PANGO_ALIGN_LEFT);
    pango_layout_set_text(line, words, -1);
    int height;
    pango_layout_get_pixel_size(line, NULL, &height);
    color(cr, argb);
    cairo_move_to(cr, x, y + round((h - height) * 0.5));
    pango_cairo_show_layout(cr, line);
    pango_font_description_free(font);
    g_object_unref(line);
}

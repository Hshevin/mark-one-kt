#pragma once

#include <gtk/gtk.h>
#include <math.h>

// The caller supplies storage for a printable ASCII key. Special keys use the shared
// logical names for both presses and releases, including the reader's zoom shortcuts.
static inline const char *marki_gtk_key_name(guint keyval, char ascii[2]) {
    guint symbol = gdk_keyval_to_lower(keyval);
    switch (symbol) {
        case GDK_KEY_Return: case GDK_KEY_KP_Enter: return "enter";
        case GDK_KEY_Tab: case GDK_KEY_ISO_Left_Tab: return "tab";
        case GDK_KEY_BackSpace: case GDK_KEY_Delete: return "delete";
        case GDK_KEY_Escape: return "escape";
        case GDK_KEY_space: return "space";
        case GDK_KEY_Page_Up: return "pageUp";
        case GDK_KEY_Page_Down: return "pageDown";
        case GDK_KEY_Left: return "left";
        case GDK_KEY_Right: return "right";
        case GDK_KEY_Up: return "up";
        case GDK_KEY_Down: return "down";
        case GDK_KEY_Home: return "home";
        case GDK_KEY_End: return "end";
        case GDK_KEY_KP_Add: case GDK_KEY_equal: return "+";
        case GDK_KEY_KP_Subtract: return "-";
        case GDK_KEY_F1: return "f1";
        case GDK_KEY_F2: return "f2";
        case GDK_KEY_F6: return "f6";
        case GDK_KEY_F3: return "f3";
        case GDK_KEY_F9: return "f9";
        case GDK_KEY_F11: return "f11";
        default:
            if (symbol < 33 || symbol > 126) return NULL;
            ascii[0] = (char)symbol;
            ascii[1] = 0;
            return ascii;
    }
}

typedef struct {
    guint32 time;
    double x, y;
} KitGtkClick;

// GTK also emits GDK_2BUTTON_PRESS after GDK_BUTTON_PRESS. Count clicks here so that
// the second press arrives once, with the correct count and the desktop's thresholds.
static inline gboolean marki_gtk_double_click(KitGtkClick *last, GtkWidget *widget, GdkEventButton *event) {
    if (event->button != 1) { last->time = 0; return FALSE; }
    guint ms, distance;
    g_object_get(gtk_widget_get_settings(widget), "gtk-double-click-time", &ms,
                 "gtk-double-click-distance", &distance, NULL);
    if (last->time && event->time - last->time <= ms &&
        fabs(event->x - last->x) <= distance && fabs(event->y - last->y) <= distance) {
        last->time = 0;
        return TRUE;
    }
    *last = (KitGtkClick){event->time, event->x, event->y};
    return FALSE;
}

// An embedded reader view consumes logical units. A standalone window requests
// discrete steps so the common window code can scale those once on every platform.
static inline gboolean marki_gtk_scroll(GdkEvent *event, double *dx, double *dy, gboolean *steps) {
    gboolean zoom = event->scroll.state & GDK_CONTROL_MASK;
    gboolean discrete = !gdk_event_get_scroll_deltas(event, dx, dy);
    if (steps) *steps = discrete;
    if (discrete) {
        double step = steps ? 1 : zoom ? 36 : 72;
        *dx = *dy = 0;
        switch (event->scroll.direction) {
            case GDK_SCROLL_UP: *dy = -step; break;
            case GDK_SCROLL_DOWN: *dy = step; break;
            case GDK_SCROLL_LEFT: *dx = -step; break;
            case GDK_SCROLL_RIGHT: *dx = step; break;
            default: return FALSE;
        }
    } else {
        *dx *= 32;
        *dy *= 32;
    }
    if ((event->scroll.state & GDK_SHIFT_MASK) && !zoom && *dx == 0) { *dx = *dy; *dy = 0; }
    return *dx != 0 || *dy != 0;
}

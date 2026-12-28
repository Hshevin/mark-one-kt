#pragma once
#include "frame.h"

typedef struct {
    GtkWidget *widget, *top;
    void *owner;
    KitFrameSignal signal;
    guint tick;
    long long token;
} GtkFrameSource;

static int frame_widget_visible(GtkWidget *widget, GtkWidget *top) {
    GdkWindow *window = top ? gtk_widget_get_window(top) : NULL;
    return window && gtk_widget_get_mapped(widget) &&
        !(gdk_window_get_state(window) & (GDK_WINDOW_STATE_ICONIFIED | GDK_WINDOW_STATE_WITHDRAWN));
}

int marki_frame_host_visible(void *window, void *hwnd) {
    (void)hwnd;
    Kit *kit = window;
    if (!kit || !kit->canvas) return 0;
    GtkWidget *top = gtk_widget_get_toplevel(kit->canvas);
    return GTK_IS_WINDOW(top) && frame_widget_visible(kit->canvas, top);
}

int marki_frame_visible(void *clock) {
    GtkFrameSource *f = clock;
    return frame_widget_visible(f->widget, f->top);
}

int marki_frame_sync(void *clock, void *hwnd, int retry) {
    (void)hwnd; (void)retry;
    return marki_frame_visible(clock) ? MARKI_FRAME_VISIBLE : 0;
}

static gboolean frame_state(GtkWidget *widget, GdkEventWindowState *event, gpointer data) {
    (void)widget;
    GtkFrameSource *f = data;
    if (event->changed_mask & (GDK_WINDOW_STATE_ICONIFIED | GDK_WINDOW_STATE_WITHDRAWN))
        f->signal(f->owner, 0, 0);
    return FALSE;
}

// A notebook page may move to a different toplevel without recreating the drawing area.
static void frame_bind_top(GtkFrameSource *f) {
    GtkWidget *top = gtk_widget_get_toplevel(f->widget);
    if (!GTK_IS_WINDOW(top)) top = NULL;
    if (f->top == top) return;
    if (f->top) {
        g_signal_handlers_disconnect_by_data(f->top, f);
        g_object_unref(f->top);
    }
    f->top = top;
    if (top) {
        g_object_ref(top);
        g_signal_connect(top, "window-state-event", G_CALLBACK(frame_state), f);
    }
}

static void frame_map(GtkWidget *widget, gpointer data) {
    (void)widget;
    GtkFrameSource *f = data;
    frame_bind_top(f);
    f->signal(f->owner, 0, 0);
}

void *marki_frame_open(void *window, void *hwnd, void *owner, KitFrameSignal signal) {
    (void)hwnd;
    Kit *kit = window;
    if (!kit || !kit->canvas) return NULL;
    GtkFrameSource *f = g_new0(GtkFrameSource, 1);
    f->owner = owner;
    f->signal = signal;
    f->widget = g_object_ref(kit->canvas);
    g_signal_connect_after(f->widget, "map", G_CALLBACK(frame_map), f);
    g_signal_connect_after(f->widget, "unmap", G_CALLBACK(frame_map), f);
    frame_bind_top(f);
    return f;
}

static gboolean frame_tick(GtkWidget *widget, GdkFrameClock *clock, gpointer data) {
    (void)widget;
    GtkFrameSource *f = data;
    f->tick = 0;
    f->signal(f->owner, f->token, gdk_frame_clock_get_frame_time(clock) * 1000);
    // The callback may have closed the surface or requested a tick on the next frame.
    return G_SOURCE_REMOVE;
}

int marki_frame_request(void *clock, long long token) {
    GtkFrameSource *f = clock;
    f->token = token;
    f->tick = gtk_widget_add_tick_callback(f->widget, frame_tick, f, NULL);
    return f->tick != 0;
}

void marki_frame_cancel(void *clock) {
    GtkFrameSource *f = clock;
    if (f->tick) gtk_widget_remove_tick_callback(f->widget, f->tick);
    f->tick = 0;
}

void marki_frame_close(void *clock) {
    GtkFrameSource *f = clock;
    marki_frame_cancel(f);
    g_signal_handlers_disconnect_by_data(f->widget, f);
    if (f->top) {
        g_signal_handlers_disconnect_by_data(f->top, f);
        g_object_unref(f->top);
    }
    g_object_unref(f->widget);
    g_free(f);
}

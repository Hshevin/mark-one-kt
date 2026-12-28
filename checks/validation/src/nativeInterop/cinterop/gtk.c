#include <gtk/gtk.h>
#include <sys/resource.h>
#include "events.h"

long long probe_peak_bytes(void) {
    struct rusage usage;
    return getrusage(RUSAGE_SELF, &usage) ? -1 : usage.ru_maxrss * 1024LL;
}

int probe_event(int event, double x, double y, double scale) {
    GtkWindow *window = NULL;
    GList *windows = gtk_window_list_toplevels();
    for (GList *l = windows; l; l = l->next)
        if (gtk_widget_get_visible(l->data) && !g_strcmp0(gtk_window_get_title(l->data), "MarkI validation"))
            window = l->data;
    g_list_free(windows);
    if (!window) return 0;
    if (event == PROBE_TEXT) {
        GtkWidget *field = gtk_window_get_focus(window);
        if (!GTK_IS_ENTRY(field)) return 0;
        gtk_entry_set_text(GTK_ENTRY(field), "probe");
        return 1;
    }
    gboolean key = event >= PROBE_F6;
    GtkWidget *overlay = gtk_bin_get_child(GTK_BIN(window));
    if (!GTK_IS_BIN(overlay)) return 0;
    GtkWidget *widget = key ? GTK_WIDGET(window) : gtk_bin_get_child(GTK_BIN(overlay));
    if (!widget || !gtk_widget_get_window(widget)) return 0;
    GdkSeat *seat = gdk_display_get_default_seat(gtk_widget_get_display(widget));
    GdkEvent *e = gdk_event_new(key ? GDK_KEY_PRESS : event == PROBE_WHEEL ? GDK_SCROLL :
                                event == PROBE_DOWN ? GDK_BUTTON_PRESS : GDK_BUTTON_RELEASE);
    e->any.window = g_object_ref(gtk_widget_get_window(widget));
    e->any.send_event = TRUE;
    gdk_event_set_device(e, key ? gdk_seat_get_keyboard(seat) : gdk_seat_get_pointer(seat));
    if (key) {
        e->key.keyval = event == PROBE_F6 ? GDK_KEY_F6 : event == PROBE_TAB ? GDK_KEY_Tab :
                        event == PROBE_SPACE ? GDK_KEY_space : GDK_KEY_Escape;
        gtk_widget_event(widget, e);
        e->type = GDK_KEY_RELEASE;
    } else if (event == PROBE_WHEEL) {
        e->scroll.x = x;
        e->scroll.y = y;
        e->scroll.direction = GDK_SCROLL_DOWN;
    } else {
        e->button.button = 1;
        e->button.x = x;
        e->button.y = y;
    }
    gtk_widget_event(widget, e);
    gdk_event_free(e);
    return 1;
}

long long probe_cpu_ns(void) {
    struct rusage u;
    if (getrusage(RUSAGE_SELF, &u)) return -1;
    return (u.ru_utime.tv_sec + u.ru_stime.tv_sec) * 1000000000LL +
           (u.ru_utime.tv_usec + u.ru_stime.tv_usec) * 1000LL;
}

#include <stdio.h>
#include <unistd.h>
long long probe_resident_bytes(void) {
    FILE *stat = fopen("/proc/self/statm", "r");
    if (!stat) return -1;
    long long total, resident;
    int valid = fscanf(stat, "%lld %lld", &total, &resident);
    fclose(stat);
    return valid == 2 ? resident * sysconf(_SC_PAGESIZE) : -1;
}

#pragma once

// A hosted view does not own the GtkWindow, its keyboard shortcuts or the main loop.
#define KIT_GTK_WHEEL 5
#define KIT_GTK_MIDDLE 8
#define KIT_GTK_DOUBLE 16

typedef void (*KitGtkPointer)(void *, int, double, double, double, double, int);
void *kit_gtk_create(void *owner, void (*draw)(void *, void *, double, double, double, int),
                     KitGtkPointer pointer, void (*change)(void *, int, const char *));
void *kit_gtk_widget(void *view);
void kit_gtk_focus_canvas(void *view);
int kit_gtk_composing(void *view);
void kit_gtk_place(void *view, double x, double y, double w, double h, int background, int foreground, int select_all);
void kit_gtk_show_editor(void *view, int visible);

#pragma once

#include "window.h"

static inline void kit_prepare_window(void) {}

unsigned kit_gtk_schedule(unsigned milliseconds, void *data, int (*run)(void *), void (*dispose)(void *));
void kit_gtk_cancel(unsigned source);
int kit_gtk_iteration(void);

// A hosted view does not own the GtkWindow, its keyboard shortcuts or the main loop.
void *kit_gtk_create(void *owner, void (*draw)(void *, void *, double, double, double, int),
                     KitPointer pointer, void (*change)(void *, int, const char *));
void *kit_gtk_widget(void *view);
void kit_gtk_focus_canvas(void *view);
void kit_gtk_show_editor(void *view, int visible);

// A custom host may keep its own event handlers and mount just the accessible drawing area.
void *kit_gtk_area_create(void);
void kit_gtk_area_bind(void *drawing, void *owner, KitAccessAction callback);
void kit_gtk_area_update(void *drawing, const KitAccessNode *nodes, int count, long long focus);
void kit_gtk_area_release(void *drawing);

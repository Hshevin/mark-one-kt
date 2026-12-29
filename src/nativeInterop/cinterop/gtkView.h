#pragma once

#include "window.h"

static inline void marki_prepare_window(void) {}

unsigned marki_gtk_schedule(unsigned milliseconds, void *data, int (*run)(void *), void (*dispose)(void *));
void marki_gtk_cancel(unsigned source);
int marki_gtk_iteration(void);

// A hosted view does not own the GtkWindow, its keyboard shortcuts or the main loop.
void *marki_gtk_create(void *owner, void (*draw)(void *, void *, double, double, double, int),
                     KitPointer pointer, void (*change)(void *, int, const char *));
void *marki_gtk_toplevel(void *widget);
void *marki_gtk_widget(void *view);
void marki_gtk_refresh_input(void *view);
void marki_gtk_focus_canvas(void *view);
void marki_gtk_show_editor(void *view, int visible);

// A custom host may keep its own event handlers and mount just the accessible drawing area.
void *marki_gtk_area_create(void);
void marki_gtk_area_bind(void *drawing, void *owner, KitAccessAction callback);
void marki_gtk_area_update(void *drawing, const KitAccessNode *nodes, int count, long long focus);
void marki_gtk_area_release(void *drawing);

// Borrow a realized top-level independently of the MarkI event loop.
void *marki_gtk_tool_bind(void *source);
int marki_gtk_tool_live(void *handle);
void marki_gtk_tool_release(void *handle);
void marki_gtk_tool_input(void *handle, const void *normal);
int marki_gtk_tool_passthrough(void *handle);
void marki_gtk_tool_set_passthrough(void *handle, int enabled);
int marki_gtk_tool_mode(void *handle);
int marki_gtk_tool_frame(void *handle, KitDesktopFrame *out, int origin);
int marki_gtk_tool_place(void *handle, int x, int y, int width, int height);
int marki_gtk_tool_request(void *handle, int dx, int dy, int button, unsigned timestamp);

#include "drawing.h"
void *marki_gtk_clip_offer(const char *selection, int *flags);
const void *marki_gtk_clip_read(void *request, int kind, int *length);
void marki_gtk_clip_release(void *request);
int marki_gtk_clip_write(const char *selection, const char *text, const char *html, const char *files,
                         KitImage *image, int limit);

#pragma once
#include "window.h"
#include "drawing.h"

#ifdef __cplusplus
extern "C" {
#endif

int marki_win_print_continue(void *context);
int marki_win_print_bitmap(void *context, KitImage *image);
void *marki_win_clip_png(KitImage *image, int limit, int *over);
void *marki_win_clip_dib(KitImage *image);
KitImage *marki_win_read_dib(const void *data, unsigned long long length, int side, int limit, int *over);

// Only a standalone application chooses the process DPI mode.
void marki_prepare_window(void);

// Borrow an ID2D1RenderTarget during a host-owned BeginDraw/EndDraw pair.
void *marki_win_borrow_canvas(void *target);
int marki_win_return_canvas(void *context);

// The embedding shell owns the parent HWND and dispatches notifications for this EDIT.
typedef void (*KitWinChange)(void *owner, int token, const char *text);
// Retain the host's existing EDIT and its event routing. Monitoring ends on WM_NCDESTROY.
int marki_win_observe_editor(void *editor, const char *label);
void *marki_win_edit(void *parent, void *owner, KitWinChange change, int token, const char *label,
                   const char *value, int multiline, int select_all, int read_only, int password);
void marki_win_label(void *editor, const char *label);
void marki_win_place(void *editor, double x, double y, double w, double h, double scale, int background, int foreground);
void marki_win_show(void *editor, int visible);
int marki_win_composing(void *editor);
void marki_win_changed(void *editor);
void *marki_win_color(void *editor, void *dc);
char *marki_win_end_edit(void *editor);
const char *marki_win_key(int vk);
int marki_win_copy(void *parent, const char *text);

// One binding per visible fragment, even when several tabs share an HWND.
int marki_win_access_request(long long l);
void *marki_win_access(void *parent, void *owner, KitAccessAction callback);
void marki_win_access_place(void *binding, double x, double y, double width, double height, double scale);
void marki_win_access_update(void *binding, const KitAccessNode *nodes, int count, long long focus);
// Obtain the current IRawElementProviderSimple on the window thread. Caller must Release.
void *marki_win_access_provider(void *binding);
long long marki_win_access_object(void *binding, unsigned long long w, long long l);
void marki_win_access_close(void *binding);

#ifdef __cplusplus
}
#endif

#pragma once

#ifdef __cplusplus
extern "C" {
#endif

// Only a standalone application chooses the process DPI mode.
void kit_prepare_window(void);

// The embedding shell owns the parent HWND and dispatches notifications for this EDIT.
typedef void (*KitWinChange)(void *owner, int token, const char *text);
void *kit_win_edit(void *parent, void *owner, KitWinChange change, int token, const char *label,
                   const char *value, int multiline, int select_all);
void kit_win_place(void *editor, double x, double y, double w, double h, double scale, int background, int foreground);
void kit_win_show(void *editor, int visible);
int kit_win_composing(void *editor);
void kit_win_changed(void *editor);
void *kit_win_color(void *editor, void *dc);
char *kit_win_end_edit(void *editor);
const char *kit_win_key(int vk);
int kit_win_copy(void *parent, const char *text);

#ifdef __cplusplus
}
#endif

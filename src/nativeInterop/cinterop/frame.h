#pragma once

#ifdef __cplusplus
extern "C" {
#endif

#ifdef _WIN32
#define MARKI_FRAME_DXGI 1
#else
#define MARKI_FRAME_DXGI 0
#endif

// All callbacks are on the UI thread. Token zero is a visibility/output change.
// A nonzero token identifies one request. A zero timestamp reports an unavailable signal.
typedef void (*KitFrameSignal)(void *owner, long long token, long long nanos);
void *marki_frame_open(void *window, void *hwnd, void *owner, KitFrameSignal signal);
int marki_frame_visible(void *clock);
int marki_frame_request(void *clock, long long token);
void marki_frame_cancel(void *clock);
void marki_frame_close(void *clock);

#ifdef __cplusplus
}
#endif

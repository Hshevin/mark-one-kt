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
#define MARKI_FRAME_VISIBLE 1
#define MARKI_FRAME_CHANGED 2
#define MARKI_FRAME_UNBOUND 4
// Recheck the live binding without calling back into the owner. A new HWND retargets
// the existing clock. Retry a failed hook only when the UI's backoff has elapsed.
int marki_frame_sync(void *clock, void *hwnd, int retry);
int marki_frame_host_visible(void *window, void *hwnd);
int marki_frame_visible(void *clock);
int marki_frame_request(void *clock, long long token);
void marki_frame_cancel(void *clock);
void marki_frame_close(void *clock);

#ifdef __cplusplus
}
#endif

#pragma once

#ifdef __cplusplus
extern "C" {
#endif

// Events run on the UI thread. String data is UTF-8, valid only until the callback returns.
enum {
    MW_READY = 1, MW_TITLE, MW_ERROR, MW_UNAVAILABLE, MW_NAVIGATE, MW_MESSAGE, MW_FOCUS, MW_NOTICE,
    MW_MAX_WIRE = 16433, MW_MAX_URL = 4096
};
typedef void (*mw_event)(void *owner, int event, const char *text);

#if defined(_WIN32)
int mw_enter_loop(void);
void mw_leave_loop(void);
#else
static inline int mw_enter_loop(void) { return 0; }
static inline void mw_leave_loop(void) {}
#endif

// One instance and one origin per visit. A null document means an approved HTTPS address.
// A non-null script is permitted only with a non-null, locally constructed document.
void *mw_create(void *parent, void *owner, mw_event callback, const char *address,
                const char *document, const char *script);
void mw_place(void *handle, double width, double height, double density, const char *name);
void mw_show(void *handle, int visible);
int mw_focus(void *handle);
int mw_post(void *handle, const char *invocation);
// Detach owner and callback synchronously before canceling outstanding platform work.
void mw_close(void *handle);

#ifdef __cplusplus
}
#endif

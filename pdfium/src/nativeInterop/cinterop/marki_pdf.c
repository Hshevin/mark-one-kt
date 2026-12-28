#if defined(__linux__) && !defined(_GNU_SOURCE)
#define _GNU_SOURCE
#endif
#include "marki_pdf.h"
#include <stdlib.h>

#ifdef _WIN32
#define WIN32_LEAN_AND_MEAN
#include <windows.h>
#define CALL __stdcall

static HMODULE load_library(const char *path) {
    if (!((path[0] && path[1] == ':' && (path[2] == '\\' || path[2] == '/')) ||
          (path[0] == '\\' && path[1] == '\\'))) return NULL;
    int n = MultiByteToWideChar(CP_UTF8, MB_ERR_INVALID_CHARS, path, -1, NULL, 0);
    if (!n) return NULL;
    wchar_t *wide = calloc((size_t)n, sizeof(*wide));
    if (!wide) return NULL;
    HMODULE module = NULL;
    if (MultiByteToWideChar(CP_UTF8, MB_ERR_INVALID_CHARS, path, -1, wide, n))
        module = LoadLibraryExW(wide, NULL, LOAD_LIBRARY_SEARCH_DLL_LOAD_DIR | LOAD_LIBRARY_SEARCH_SYSTEM32);
    free(wide);
    return module;
}
static void unload(void *module) { FreeLibrary((HMODULE)module); }
static void *symbol(void *module, const char *name) {
    return (void *)GetProcAddress((HMODULE)module, name);
}
#else
#include <dlfcn.h>
#define CALL
static void *load_library(const char *path) {
    /* A closed runtime can remain mapped after dlclose. Ownership is explicit. */
    return path[0] == '/' ? dlopen(path, RTLD_NOW | RTLD_LOCAL) : NULL;
}
static void unload(void *module) { dlclose(module); }
static void *symbol(void *module, const char *name) {
    return dlsym(module ? module : RTLD_DEFAULT, name);
}
#endif

/* PDFium public/fpdfview.h ABI. Keep the ABI table private to this optional module.
 * In particular, FPDF_DWORD is unsigned long, not size_t, on 64-bit Windows. */
typedef struct fpdf_document_t__ *Doc;
typedef struct fpdf_page_t__ *Page;
typedef struct fpdf_bitmap_t__ *Bitmap;
struct MarkiPdf {
    void *owned_module;
    void (CALL *init)(void);
    void (CALL *destroy)(void);
    Doc (CALL *open)(const char *, const char *);
    unsigned long (CALL *last_error)(void);
    int (CALL *count)(Doc);
    void (CALL *close)(Doc);
    Page (CALL *page)(Doc, int);
    void (CALL *close_page)(Page);
    float (CALL *width)(Page);
    float (CALL *height)(Page);
    Bitmap (CALL *create)(int, int, int, void *, int);
    int (CALL *fill)(Bitmap, int, int, int, int, unsigned long);
    void (CALL *render)(Bitmap, Page, int, int, int, int, int, int);
    void (CALL *drop)(Bitmap);
};

static MarkiPdf *bind_api(void *module, int own) {
    MarkiPdf *a = calloc(1, sizeof(*a));
    if (!a) return NULL;
#define BIND(field, name) do { \
    a->field = (__typeof__(a->field))symbol(module, #name); \
    if (!a->field) { free(a); return NULL; } \
} while (0)
    BIND(create, FPDFBitmap_CreateEx);
    BIND(fill, FPDFBitmap_FillRect);
    BIND(render, FPDF_RenderPageBitmap);
    BIND(drop, FPDFBitmap_Destroy);
    BIND(open, FPDF_LoadDocument);
    BIND(last_error, FPDF_GetLastError);
    BIND(count, FPDF_GetPageCount);
    BIND(close, FPDF_CloseDocument);
    BIND(page, FPDF_LoadPage);
    BIND(close_page, FPDF_ClosePage);
    BIND(width, FPDF_GetPageWidthF);
    BIND(height, FPDF_GetPageHeightF);
    if (own) {
        BIND(init, FPDF_InitLibrary);
        BIND(destroy, FPDF_DestroyLibrary);
        a->owned_module = module;
        a->init();
    }
#undef BIND
    return a;
}

MarkiPdf *marki_pdf_load(const char *absolute_path) {
    void *module = load_library(absolute_path);
    if (!module) return NULL;
    MarkiPdf *a = bind_api(module, 1);
    if (!a) unload(module);
    return a;
}

MarkiPdf *marki_pdf_attach(void *module) {
#ifdef _WIN32
    if (!module) module = GetModuleHandleW(L"pdfium.dll");
    if (!module) return NULL;
#endif
    return bind_api(module, 0);
}

void marki_pdf_release(MarkiPdf *a) {
    if (a->owned_module) {
        a->destroy();
        unload(a->owned_module);
    }
    free(a);
}

void *marki_pdf_open(MarkiPdf *a, const char *file, const char *password) {
    return a->open(file, password);
}
int marki_pdf_error(MarkiPdf *a) { return (int)a->last_error(); }
int marki_pdf_count(MarkiPdf *a, void *doc) { return a->count(doc); }
void marki_pdf_close(MarkiPdf *a, void *doc) { a->close(doc); }
void *marki_pdf_page(MarkiPdf *a, void *doc, int index) { return a->page(doc, index); }
void marki_pdf_close_page(MarkiPdf *a, void *page) { a->close_page(page); }
float marki_pdf_width(MarkiPdf *a, void *page) { return a->width(page); }
float marki_pdf_height(MarkiPdf *a, void *page) { return a->height(page); }

int marki_pdf_paint(MarkiPdf *a, void *page, void *base, int stride, int w, int h,
                    int x, int y, int page_w, int page_h, int rotation, int flags) {
    /* The caller owns the page and buffer. A subrectangle can start midway through a row. */
    const int bgrx = 3; /* FPDFBitmap_BGRx */
    Bitmap bitmap = a->create(w, h, bgrx, base, stride);
    if (!bitmap) return 0;
    int ok = a->fill(bitmap, 0, 0, w, h, 0xffffffffUL);
    if (ok) a->render(bitmap, page, x, y, page_w, page_h, rotation, flags);
    a->drop(bitmap);
    return ok;
}

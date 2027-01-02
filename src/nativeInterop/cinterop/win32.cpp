#define _WIN32_WINNT 0x0A00
#define UNICODE
#define NOMINMAX
#include <windows.h>
#include <windowsx.h>
#include <commdlg.h>
#include <shellapi.h>
#include <shobjidl.h>
#include <commctrl.h>
#include <imm.h>
#include <oleacc.h>
#include "winCanvas.h"
#include <math.h>
#include <wchar.h>
#include "window.h"
#include "winView.h"

template<class T> static void release(T *&ptr) {
    if (ptr) ptr->Release();
    ptr = nullptr;
}

struct Wide {
    wchar_t *text;
    explicit Wide(const char *utf8, bool crlf = false) {
        int n = MultiByteToWideChar(CP_UTF8, 0, utf8, -1, nullptr, 0);
        if (n <= 0) abort();
        text = (wchar_t *)calloc(crlf ? (size_t)n * 2 : n, sizeof(wchar_t));
        if (!text || !MultiByteToWideChar(CP_UTF8, 0, utf8, -1, text, n)) abort();
        if (crlf) {
            int count = 0;
            for (int i = 0; i < n; ++i) if (text[i] == L'\n' && (!i || text[i-1] != L'\r')) ++count;
            for (int i = n - 1; i >= 0 && count; --i) {
                text[i + count] = text[i];
                if (text[i] == L'\n' && (!i || text[i-1] != L'\r')) text[i + --count] = L'\r';
            }
        }
    }
    ~Wide() { free(text); }
};

static char *utf8(const wchar_t *text) {
    int n = WideCharToMultiByte(CP_UTF8, 0, text, -1, nullptr, 0, nullptr, nullptr);
    if (n <= 0) return nullptr;
    char *out = (char *)malloc(n);
    if (!out) return nullptr;
    if (!WideCharToMultiByte(CP_UTF8, 0, text, -1, out, n, nullptr, nullptr)) {
        free(out);
        return nullptr;
    }
    char *dest = out;
    for (const char *p = out; *p; ++p) if (*p != '\r' || p[1] != '\n') *dest++ = *p;
    *dest = 0;
    return out;
}
void marki_dispose(char *value) { free(value); }

#include "winTarget.h"

// UI Automation and text services call back into the window thread only when it is an STA.
// In an MTA they use RPC threads and race with the UI. Enter once and stay until the thread
// ends: rebuilding the apartment for each window or tab loses the published UIA providers.
// A host that already chose an MTA keeps it.
static void enterApartment() {
    static thread_local bool entered;
    if (!entered) entered = SUCCEEDED(CoInitializeEx(nullptr, COINIT_APARTMENTTHREADED));
}

struct Kit {
    KitEvents events;
    KitContext context;
    KitOpenFiles files;
    void (*childClosed)(void *);
    HWND window, editor;
    HIMC canvasInput;
    bool editorHidden, firstPlacement;
    void *accessOwner, *access;
    KitAccessAction accessAction;
    ATOM kind;
    int minWidth, minHeight;
    double scale;
    bool ended, hidden;
    UINT releaseMessage;
    HCURSOR resizeCursor;
    WinCanvas drawing;
    WinTarget target;
};

void *marki_dialog_parent(void *window) { return ((Kit *)window)->window; }

struct DialogWatch {
    HWND parent;
    void *owner;
    void (*closed)(void *);
};

static LRESULT CALLBACK dialogParentMessage(HWND window, UINT message, WPARAM wp, LPARAM lp,
                                            UINT_PTR, DWORD_PTR data) {
    if (message == WM_DESTROY || message == WM_NCDESTROY) {
        auto watch = (DialogWatch *)data;
        watch->closed(watch->owner); // removes and frees the subclass
    }
    return DefSubclassProc(window, message, wp, lp);
}

void *marki_dialog_watch(void *parent, void *owner, void (*closed)(void *)) {
    auto window = (HWND)parent;
    if (GetWindowThreadProcessId(window, nullptr) != GetCurrentThreadId()) return nullptr;
    auto watch = (DialogWatch *)malloc(sizeof(DialogWatch));
    if (!watch) return nullptr;
    *watch = {window, owner, closed};
    if (SetWindowSubclass(window, dialogParentMessage, (UINT_PTR)watch, (DWORD_PTR)watch)) return watch;
    free(watch);
    return nullptr;
}

void marki_dialog_unwatch(void *monitor) {
    auto watch = (DialogWatch *)monitor;
    RemoveWindowSubclass(watch->parent, dialogParentMessage, (UINT_PTR)watch);
    free(watch);
}

#include "winPrint.h"
#include "winDesktop.h"
#include "winChild.h"
#include "winDamage.h"
#include "winFrame.h"

static bool systemDark() {
    DWORD light = 1, size = sizeof(light);
    RegGetValueW(HKEY_CURRENT_USER, L"Software\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize",
                 L"AppsUseLightTheme", RRF_RT_REG_DWORD, nullptr, &light, &size);
    return !light;
}

static D2D1_RECT_F rect(double x, double y, double w, double h) {
    return D2D1::RectF((float)x, (float)y, (float)(x+w), (float)(y+h));
}
static ID2D1SolidColorBrush *ink(WinCanvas *k, unsigned argb) {
    k->brush->SetColor(D2D1::ColorF(argb & 0xffffff, (argb >> 24) / 255.f));
    return k->brush;
}
static void popMask(WinCanvas *k, Mask *entry);

static void popClips(WinCanvas *k, int depth) {
    while (k->clips > depth) {
        Mask *mask = k->masks;
        if (mask && mask->depth == k->clips) {
            popMask(k, mask);
            k->masks = mask->previous;
            free(mask);
        } else k->target->PopAxisAlignedClip();
        --k->clips;
    }
}

static void finishClips(WinCanvas *canvas) {
    canvas->failedSaves = 0;
    while (canvas->top) marki_restore(canvas);
    popClips(canvas, 0);
}

#include "winDrawing.h"
#include "winClipboard.h"

struct BorrowedCanvas {
    WinCanvas drawing;
    D2D1_MATRIX_3X2_F original;
};

static void releaseBorrow(BorrowedCanvas *frame) {
    release(frame->drawing.brush);
    release(frame->drawing.write);
    release(frame->drawing.d2d);
    // The host keeps the target alive throughout this synchronous scope.
    free(frame);
}

void *marki_win_borrow_canvas(void *target) {
    if (!target) return nullptr;
    auto *frame = (BorrowedCanvas *)calloc(1, sizeof(BorrowedCanvas));
    if (!frame) return nullptr;
    WinCanvas &k = frame->drawing;
    k.target = static_cast<ID2D1RenderTarget *>(target);
    k.target->GetFactory(&k.d2d);
    if (!GetUserDefaultLocaleName(k.locale, LOCALE_NAME_MAX_LENGTH)) wcscpy(k.locale, L"en-US");
    if (!k.d2d || FAILED(DWriteCreateFactory(DWRITE_FACTORY_TYPE_SHARED,
            __uuidof(IDWriteFactory), (IUnknown **)&k.write)) ||
        FAILED(k.target->CreateSolidColorBrush(D2D1::ColorF(0u), &k.brush))) {
        releaseBorrow(frame);
        return nullptr;
    }
    k.target->GetTransform(&frame->original);
    return &k;
}

int marki_win_return_canvas(void *context) {
    auto *frame = (BorrowedCanvas *)context;
    WinCanvas &k = frame->drawing;
    // Depth zero here means the host's existing clip stack, not an empty D2D stack.
    finishClips(&k);
    k.target->SetTransform(frame->original);
    const bool ok = !k.failed;
    releaseBorrow(frame);
    return ok;
}

void marki_save(void *canvas) {
    WinCanvas *k = (WinCanvas *)canvas;
    Saved *item = k->failedSaves ? nullptr : (Saved *)malloc(sizeof(Saved));
    if (!item) {
        ++k->failedSaves;
        k->failed = true;
        return;
    }
    k->target->GetTransform(&item->transform);
    item->clips = k->clips;
    item->previous = k->top;
    k->top = item;
}
void marki_restore(void *canvas) {
    WinCanvas *k = (WinCanvas *)canvas;
    if (k->failedSaves) {
        --k->failedSaves;
        return;
    }
    Saved *item = k->top;
    if (!item) return;
    popClips(k, item->clips);
    k->target->SetTransform(item->transform);
    k->top = item->previous;
    free(item);
}
void marki_translate(void *canvas, double x, double y) {
    marki_concat(canvas, 1, 0, 0, 1, x, y);
}
void marki_clip(void *canvas, double x, double y, double w, double h) {
    WinCanvas *k = (WinCanvas *)canvas;
    D2D1_MATRIX_3X2_F transform;
    k->target->GetTransform(&transform);
    if (transform._12 != 0 || transform._21 != 0) {
        // An axis-aligned clip would only clip to the rotated rectangle's bounding box.
        ID2D1RectangleGeometry *mask = nullptr;
        if (SUCCEEDED(k->d2d->CreateRectangleGeometry(rect(x, y, w, h), &mask))) {
            const bool ok = pushMask(k, mask);
            release(mask);
            if (ok) return;
        }
        failedCommand(k, true);
        return;
    }
    // Freeze the clip in target DIPs. Some renderers apply DPI to the rectangle
    // before adding the transform's (still logical) translation. Mapping both
    // corners here also handles reflections and negative dirty-region offsets.
    auto clip = rect(x, y, w, h);
    const bool mapped = transform._31 != 0 || transform._32 != 0 ||
        transform._11 != 1 || transform._22 != 1;
    if (w <= 0 || h <= 0) clip = D2D1::RectF();
    else if (mapped) {
        const float x0 = clip.left * transform._11 + transform._31;
        const float x1 = clip.right * transform._11 + transform._31;
        const float y0 = clip.top * transform._22 + transform._32;
        const float y1 = clip.bottom * transform._22 + transform._32;
        clip = D2D1::RectF(fminf(x0, x1), fminf(y0, y1), fmaxf(x0, x1), fmaxf(y0, y1));
    }
    if (mapped) k->target->SetTransform(D2D1::Matrix3x2F::Identity());
    k->target->PushAxisAlignedClip(clip, D2D1_ANTIALIAS_MODE_ALIASED);
    if (mapped) k->target->SetTransform(transform);
    ++k->clips;
}
void marki_fill(void *canvas, double x, double y, double w, double h, int color) {
    WinCanvas *k = (WinCanvas *)canvas;
    k->target->FillRectangle(rect(x, y, w, h), ink(k, color));
}
void marki_circle(void *canvas, double x, double y, double radius, int color) {
    WinCanvas *k = (WinCanvas *)canvas;
    k->target->FillEllipse(D2D1::Ellipse(D2D1::Point2F((float)x,(float)y), (float)radius, (float)radius), ink(k, color));
}
void marki_curve(void *canvas, double x, double y, double cx, double cy, double dx, double dy,
               double ex, double ey, double width, int color) {
    WinCanvas *k = (WinCanvas *)canvas;
    auto a = D2D1::Point2F((float)x, (float)y);
    auto b = D2D1::Point2F((float)ex, (float)ey);
    if (cx == x && cy == y && dx == ex && dy == ey) {
        k->target->DrawLine(a, b, ink(k, color), (float)width);
        return;
    }
    ID2D1PathGeometry *path = nullptr;
    ID2D1GeometrySink *sink = nullptr;
    if (SUCCEEDED(k->d2d->CreatePathGeometry(&path)) && SUCCEEDED(path->Open(&sink))) {
        sink->BeginFigure(a, D2D1_FIGURE_BEGIN_HOLLOW);
        sink->AddBezier(D2D1::BezierSegment(D2D1::Point2F((float)cx,(float)cy),
                                           D2D1::Point2F((float)dx,(float)dy), b));
        sink->EndFigure(D2D1_FIGURE_END_OPEN);
        if (SUCCEEDED(sink->Close())) k->target->DrawGeometry(path, ink(k, color), (float)width);
    }
    release(sink);
    release(path);
}
static IDWriteTextFormat *textFormat(WinCanvas *k, double size, int face, int fixed) {
    IDWriteTextFormat *format = nullptr;
    if (FAILED(k->write->CreateTextFormat(fixed ? L"Consolas" : L"Segoe UI", nullptr,
            face & MARKI_FONT_BOLD ? DWRITE_FONT_WEIGHT_BOLD : DWRITE_FONT_WEIGHT_NORMAL,
            face & MARKI_FONT_ITALIC ? DWRITE_FONT_STYLE_ITALIC : DWRITE_FONT_STYLE_NORMAL,
            DWRITE_FONT_STRETCH_NORMAL, (float)size, k->locale, &format))) return nullptr;
    format->SetWordWrapping(DWRITE_WORD_WRAPPING_NO_WRAP);
    return format;
}

// DirectWrite measures in DIPs with the shared system collection, including on WIC targets.
// Keep one reference for identity comparison, never a drawing target, layout or user text.
static volatile LONG64 fontChanges = 0;
unsigned long long marki_text_epoch(void *window, void *canvas) {
    WinCanvas *k = canvas ? (WinCanvas *)canvas : &((Kit *)window)->drawing;
    struct Fonts {
        IDWriteFontCollection *collection;
        LONG64 changes;
        unsigned long long epoch;
        wchar_t locale[LOCALE_NAME_MAX_LENGTH];
        ~Fonts() { release(collection); }
    };
    static thread_local Fonts last = {};
    IDWriteFontCollection *current = nullptr;
    if (!k->write || FAILED(k->write->GetSystemFontCollection(&current, FALSE)) || !current) return 0;
    LONG64 changes = InterlockedCompareExchange64(&fontChanges, 0, 0);
    if (last.collection != current || last.changes != changes || wcscmp(last.locale, k->locale)) {
        release(last.collection);
        last.collection = current;
        last.changes = changes;
        wcscpy(last.locale, k->locale);
        ++last.epoch;
    } else current->Release();
    return last.epoch;
}

double marki_measure(void *window, void *canvas, const char *words, double size, int face, int fixed) {
    WinCanvas *k = canvas ? (WinCanvas *)canvas : &((Kit *)window)->drawing;
    IDWriteTextFormat *format = textFormat(k, size, face, fixed);
    if (!format) return -1;
    IDWriteTextLayout *layout = nullptr;
    Wide text(words);
    DWRITE_TEXT_METRICS metrics = {};
    double width = -1;
    if (SUCCEEDED(k->write->CreateTextLayout(text.text, (UINT32)wcslen(text.text), format, 65536, 1024, &layout))
        && SUCCEEDED(layout->GetMetrics(&metrics))) width = metrics.widthIncludingTrailingWhitespace;
    release(layout);
    release(format);
    return width;
}
void marki_text(void *canvas, double x, double y, double w, double h, const char *words,
              double size, int color, int face, int center, int fixed) {
    WinCanvas *k = (WinCanvas *)canvas;
    IDWriteTextFormat *format = textFormat(k, size, face, fixed);
    if (!format) return;
    format->SetParagraphAlignment(DWRITE_PARAGRAPH_ALIGNMENT_CENTER);
    if (center) format->SetTextAlignment(DWRITE_TEXT_ALIGNMENT_CENTER);
    IDWriteInlineObject *dots = nullptr;
    if (SUCCEEDED(k->write->CreateEllipsisTrimmingSign(format, &dots))) {
        DWRITE_TRIMMING trim = {DWRITE_TRIMMING_GRANULARITY_CHARACTER, 0, 0};
        format->SetTrimming(&trim, dots);
        dots->Release();
    }
    Wide line(words);
    // A WIC update has a smaller target and an integral device-pixel translation.
    // DirectWrite can snap the baseline differently if the offset lives in the
    // transform. Put pure translations in the layout rectangle on both paths.
    D2D1_MATRIX_3X2_F transform;
    bool translated = false;
    if (k->bitmap) {
        k->target->GetTransform(&transform);
        translated = transform._11 == 1 && transform._22 == 1 && transform._12 == 0 &&
            transform._21 == 0 && (transform._31 != 0 || transform._32 != 0);
        if (translated) {
            k->target->SetTransform(D2D1::Matrix3x2F::Identity());
            x += transform._31;
            y += transform._32;
        }
    }
    k->target->DrawText(line.text, (UINT32)wcslen(line.text), format, rect(x, y, w, h), ink(k, color), D2D1_DRAW_TEXT_OPTIONS_CLIP);
    if (translated) k->target->SetTransform(transform);
    format->Release();
}

static void failedDraw(Kit *k, HRESULT error) {
    if (error == DXGI_ERROR_WAS_STILL_DRAWING &&
        (k->target.timer || k->target.reset || k->target.repaint ||
         !k->window || !IsWindowVisible(k->window) || IsIconic(k->window))) return;
    if (k->target.failed(k->drawing, error)) marki_invalidate(k);
}

static void draw(Kit *k, const RECT &update) {
    RECT box;
    if (!GetClientRect(k->window, &box) || box.right <= 0 || box.bottom <= 0 || IsIconic(k->window)) return;
    D2D1_SIZE_U pixels = D2D1::SizeU(box.right, box.bottom);
    WinCanvas &canvas = k->drawing;
    WinTarget &target = k->target;
    HRESULT hr = target.prepare(canvas, k->window, pixels);
    if (FAILED(hr)) return failedDraw(k, hr);
    // Full exposures may include applications drawing translucent primitives directly.
    // Preserve destination pixels only when the host has a real subrectangle to repair.
    const bool retained = target.valid && !IsRectEmpty(&update) &&
        (update.left > box.left || update.top > box.top || update.right < box.right || update.bottom < box.bottom);
    canvas.target->SetDpi((float)(96 * k->scale), (float)(96 * k->scale));
    canvas.inWindow = true;
    canvas.failed = false;
    canvas.target->BeginDraw();
    canvas.target->SetTransform(D2D1::Matrix3x2F::Identity());
    if (!retained) canvas.target->Clear(D2D1::ColorF(0u));
    WinDamageScope damage(&canvas, update, k->scale, retained);
    k->events.paint(k->events.owner, &canvas, box.right / k->scale, box.bottom / k->scale, k->scale, systemDark());
    finishClips(&canvas);
    target.lastResult = target.finish(canvas);
    if (FAILED(target.lastResult)) failedDraw(k, target.lastResult);
}

static char *contents(HWND editor) {
    int n = GetWindowTextLengthW(editor) + 1;
    wchar_t *text = (wchar_t *)calloc(n, sizeof(wchar_t));
    if (!text) return nullptr;
    GetWindowTextW(editor, text, n);
    char *result = utf8(text);
    free(text);
    return result;
}
// Both a standalone window and an embedded content area use the same native editor.
// Its state belongs to the EDIT, not the parent. Never keep a second HWND or drawing target.
struct Edit {
    void *owner;
    KitWinChange change;
    int token;
    bool composing, readOnly;
    wchar_t *label;
    IAccPropServices *properties;
    HFONT font;
    double scale;
    COLORREF background, foreground;
};

static const wchar_t editKey[] = L"Kit.WinEdit";
static Edit *editor(void *handle) {
    return handle ? (Edit *)GetPropW((HWND)handle, editKey) : nullptr;
}
int marki_win_composing(void *handle) {
    Edit *edit = editor(handle);
    return edit && edit->composing;
}
int marki_composing(void *window) { return marki_win_composing(((Kit *)window)->editor); }
void marki_context_bind(void *window, KitContext callback) { ((Kit *)window)->context = callback; }

void marki_files_bind(void *window, KitOpenFiles callback) {
    Kit *k = (Kit *)window;
    k->files = callback;
    DragAcceptFiles(k->window, callback != nullptr);
}

static bool localDrivePath(const wchar_t *path) {
    // Accept an absolute drive path, including its extended-length spelling. Reject UNC,
    // device names, drive-relative paths and drive letters mapped to a network share.
    if (wcsncmp(path, L"\\\\?\\", 4) == 0) path += 4;
    wchar_t letter = path[0];
    if (!((letter >= L'A' && letter <= L'Z') || (letter >= L'a' && letter <= L'z')) ||
        path[1] != L':' || (path[2] != L'\\' && path[2] != L'/')) return false;
    wchar_t root[] = {letter, L':', L'\\', 0};
    return GetDriveTypeW(root) != DRIVE_REMOTE;
}

static void receiveFiles(Kit *k, HDROP drop) {
    UINT count = k->files ? DragQueryFileW(drop, 0xffffffff, nullptr, 0) : 0;
    char **paths = count > 0 && count <= INT_MAX ? (char **)calloc(count, sizeof(char *)) : nullptr;
    int accepted = 0;
    if (paths) for (UINT i = 0; i < count; ++i) {
        UINT length = DragQueryFileW(drop, i, nullptr, 0);
        if (!length || length >= INT_MAX) continue;
        wchar_t *path = (wchar_t *)calloc((size_t)length + 1, sizeof(wchar_t));
        if (!path) break;
        if (DragQueryFileW(drop, i, path, length + 1) == length && localDrivePath(path)) {
            char *text = utf8(path);
            if (text) paths[accepted++] = text;
        }
        free(path);
    }
    POINT point = {};
    DragQueryPoint(drop, &point);
    DragFinish(drop);
    if (accepted) k->files(k->events.owner, paths, accepted, point.x / k->scale, point.y / k->scale);
    for (int i = 0; i < accepted; ++i) free(paths[i]);
    free(paths);
}
void marki_win_changed(void *handle) {
    Edit *edit = editor(handle);
    if (!edit || !edit->change || edit->composing || edit->readOnly) return;
    char *text = contents((HWND)handle);
    if (text) edit->change(edit->owner, edit->token, text);
    free(text);
}

// A cue banner is ignored on multiline EDITs. Annotate the system control on demand
// without replacing its own text, password, selection or IME accessibility provider.
static const MSAAPROPID editorNames[] = {
    // UIAutomationCoreApi.h: Name_Property_GUID (missing in the MinGW headers).
    {0xc3a6921b, 0x4a99, 0x44f1, {0xbc,0xa6,0x61,0x18,0x70,0x52,0xc4,0x31}},
    PROPID_ACC_NAME
};
static void labelEditor(HWND window, Edit *edit) {
    wchar_t *label = edit->label;
    edit->label = nullptr;
    enterApartment();
    IAccPropServices *props = nullptr;
    if (SUCCEEDED(CoCreateInstance(CLSID_AccPropServices, nullptr, CLSCTX_INPROC_SERVER,
                                   IID_IAccPropServices, (void **)&props))) {
        for (const auto &name : editorNames)
            if (editor(window) == edit) props->SetHwndPropStr(window, OBJID_CLIENT, CHILDID_SELF, name, label);
    }
    free(label);
    if (editor(window) == edit) edit->properties = props;
    else release(props);
}
static LRESULT CALLBACK editMessage(HWND window, UINT message, WPARAM wp, LPARAM lp, UINT_PTR id, DWORD_PTR ref) {
    Edit *edit = (Edit *)ref;
    if (!edit) return DefSubclassProc(window, message, wp, lp);
    if (message == WM_GETOBJECT && edit->label && marki_win_access_request(lp)) {
        labelEditor(window, edit);
        if (editor(window) != edit) return 0;
    }
    if (message == WM_IME_STARTCOMPOSITION) edit->composing = true;
    if (message == WM_NCDESTROY) {
        RemovePropW(window, editKey);
        RemoveWindowSubclass(window, editMessage, id);
        if (edit->properties)
            edit->properties->ClearHwndProps(window, OBJID_CLIENT, CHILDID_SELF, editorNames, ARRAYSIZE(editorNames));
    }
    LRESULT result = DefSubclassProc(window, message, wp, lp);
    if (message == WM_NCDESTROY) {
        if (edit->font) DeleteObject(edit->font);
        free(edit->label);
        release(edit->properties);
        free(edit);
    } else if (message == WM_IME_ENDCOMPOSITION && editor(window) == edit) {
        edit->composing = false;
        marki_win_changed(window);
    }
    return result;
}

// The same subclass supplies a name and observes composition for the shell's own fields.
// Only kit-created editors get an owner and a change callback.
static Edit *observeEditor(HWND window, const char *label) {
    if (!window || editor(window)) return nullptr;
    Wide cue(label);
    if (*cue.text && !(GetWindowLongW(window, GWL_STYLE) & ES_MULTILINE))
        SendMessageW(window, EM_SETCUEBANNER, TRUE, (LPARAM)cue.text);
    Edit *edit = (Edit *)calloc(1, sizeof(Edit));
    if (!edit || !SetPropW(window, editKey, edit) || !SetWindowSubclass(window, editMessage, 1, (DWORD_PTR)edit)) {
        RemovePropW(window, editKey);
        free(edit);
        return nullptr;
    }
    if (*cue.text) {
        edit->label = cue.text;
        cue.text = nullptr;
    }
    return edit;
}

void marki_title(void *window, const char *title) {
    auto w = (Kit *)window;
    if (w->window) SetWindowTextW(w->window, Wide(title).text);
}

char *marki_languages(void) {
    ULONG count = 0, size = 0;
    GetUserPreferredUILanguages(MUI_LANGUAGE_NAME, &count, nullptr, &size);
    if (size >= 2) {
        auto names = (wchar_t *)calloc(size, sizeof(wchar_t));
        if (!names) return nullptr;
        if (GetUserPreferredUILanguages(MUI_LANGUAGE_NAME, &count, names, &size) && size >= 2) {
            for (ULONG i = 0; i < size - 2; i++) if (!names[i]) names[i] = L'\n';
            char *result = utf8(names);
            free(names);
            return result;
        }
        free(names);
    }
    wchar_t name[LOCALE_NAME_MAX_LENGTH];
    return GetUserDefaultLocaleName(name, LOCALE_NAME_MAX_LENGTH) ? utf8(name) : nullptr;
}

void marki_win_label(void *handle, const char *label) {
    auto window = (HWND)handle;
    Edit *edit = window ? editor(window) : nullptr;
    if (!edit) return;
    Wide cue(label);
    if (!(GetWindowLongW(window, GWL_STYLE) & ES_MULTILINE))
        SendMessageW(window, EM_SETCUEBANNER, TRUE, (LPARAM)cue.text);
    if (editor(window) != edit) return;
    if (auto props = edit->properties) {
        props->AddRef();
        for (const auto &name : editorNames)
            if (editor(window) == edit) props->SetHwndPropStr(window, OBJID_CLIENT, CHILDID_SELF, name, cue.text);
        props->Release();
    } else {
        free(edit->label);
        edit->label = cue.text;
        cue.text = nullptr;
    }
    if (editor(window) == edit) NotifyWinEvent(EVENT_OBJECT_NAMECHANGE, window, OBJID_CLIENT, CHILDID_SELF);
}

void marki_editor_label(void *window, const char *label) {
    marki_win_label(((Kit *)window)->editor, label);
}

int marki_win_observe_editor(void *handle, const char *label) {
    return observeEditor((HWND)handle, label) != nullptr;
}

void *marki_win_edit(void *parent, void *owner, KitWinChange change, int token, const char *label,
                   const char *value, int multiline, int select_all, int read_only, int password) {
    if (multiline && password) return nullptr; // Win32 ignores ES_PASSWORD on multiline edits.
    Wide text(value, true);
    DWORD style = WS_CHILD | (multiline ? ES_MULTILINE | ES_AUTOVSCROLL | ES_WANTRETURN | WS_VSCROLL : ES_AUTOHSCROLL);
    if (read_only) style |= ES_READONLY;
    if (password) style |= ES_PASSWORD;
    HWND window = CreateWindowExW(0, L"EDIT", text.text, style, 0, 0, 1, 1, (HWND)parent, nullptr, GetModuleHandleW(nullptr), nullptr);
    if (!window) return nullptr;
    Edit *edit = observeEditor(window, label);
    if (!edit) {
        DestroyWindow(window);
        return nullptr;
    }
    edit->owner = owner;
    edit->change = change;
    edit->token = token;
    edit->readOnly = read_only;
    SendMessageW(window, EM_SETLIMITTEXT, 0, 0);
    SendMessageW(window, EM_SETSEL, select_all ? 0 : INT_MAX, select_all ? -1 : INT_MAX);
    return window;
}

static COLORREF rgb(int argb) { return RGB(argb >> 16, argb >> 8, argb); }
void marki_win_place(void *handle, double x, double y, double w, double h, double scale, int background, int foreground) {
    HWND window = (HWND)handle;
    Edit *edit = editor(window);
    if (!edit) return;
    edit->background = rgb(background);
    edit->foreground = rgb(foreground);
    if (edit->scale != scale) {
        edit->scale = scale;
        HFONT old = edit->font;
        edit->font = CreateFontW(-(int)round(14 * scale), 0, 0, 0, FW_NORMAL, 0, 0, 0, DEFAULT_CHARSET,
                                 0, 0, CLEARTYPE_QUALITY, 0, L"Segoe UI");
        SendMessageW(window, WM_SETFONT, (WPARAM)edit->font, TRUE);
        if (old) DeleteObject(old);
    }
    int top = (int)round(y*scale), height = (int)round(h*scale);
    // A single-line EDIT always writes at its top edge and ignores EM_SETRECT. The field around it
    // has the same background, so a control of one line in the middle looks the same.
    if (!(GetWindowLongW(window, GWL_STYLE) & ES_MULTILINE)) {
        HDC dc = GetDC(window);
        HGDIOBJ previous = SelectObject(dc, edit->font);
        TEXTMETRICW metrics;
        if (GetTextMetricsW(dc, &metrics) && metrics.tmHeight < height) {
            top += (height - metrics.tmHeight) / 2;
            height = metrics.tmHeight;
        }
        SelectObject(dc, previous);
        ReleaseDC(window, dc);
    }
    MoveWindow(window, (int)round(x*scale), top, (int)round(w*scale), height, TRUE);
    InvalidateRect(window, nullptr, TRUE);
}
void marki_win_show(void *handle, int visible) {
    HWND window = (HWND)handle;
    if (visible) {
        ShowWindow(window, SW_SHOWNA);
        // A background paint may uncover an editor after a panel closes.
        HWND root = GetAncestor(window, GA_ROOT);
        HWND focus = GetFocus();
        if (root && root == GetActiveWindow() && !IsIconic(root) && IsWindowVisible(window)
            && (!focus || focus == root || focus == GetParent(window))) SetFocus(window);
    } else {
        if (GetFocus() == window) SetFocus(GetParent(window));
        ShowWindow(window, SW_HIDE);
    }
}
void *marki_win_color(void *handle, void *context) {
    Edit *edit = editor(handle);
    if (!edit) return nullptr;
    HDC dc = (HDC)context;
    SetBkColor(dc, edit->background);
    SetTextColor(dc, edit->foreground);
    SetDCBrushColor(dc, edit->background);
    return GetStockObject(DC_BRUSH);
}
char *marki_win_end_edit(void *handle) {
    HWND window = (HWND)handle;
    Edit *edit = editor(window);
    if (!edit) return nullptr;
    // Completion and focus transfer can both synchronously send EN_CHANGE.
    edit->change = nullptr;
    if (edit->composing) {
        HIMC ctx = ImmGetContext(window);
        if (ctx) {
            ImmNotifyIME(ctx, NI_COMPOSITIONSTR, CPS_COMPLETE, 0);
            ImmReleaseContext(window, ctx);
        }
    }
    if (GetFocus() == window) SetFocus(GetParent(window));
    if (editor(window) != edit) return nullptr;
    char *value = edit->composing || edit->readOnly ? nullptr : contents(window);
    DestroyWindow(window);
    return value;
}

int marki_edit(void *window, int token, const char *label, const char *value, int multiline, int select_all,
             int read_only, int password) {
    Kit *k = (Kit *)window;
    k->editorHidden = false;
    k->editor = (HWND)marki_win_edit(k->window, k->events.owner, k->events.change, token, label, value,
                                   multiline, select_all, read_only, password);
    k->firstPlacement = k->editor && !multiline;
    return k->editor != nullptr;
}
void marki_place(void *window, double x, double y, double w, double h, int background, int foreground) {
    Kit *k = (Kit *)window;
    if (!k->editor) return;
    marki_win_place(k->editor, x, y, w, h, k->scale, background, foreground);
    if (k->firstPlacement && k->editor) {
        // EDIT computed its horizontal scroll at the initial 1x1 size. Reveal the start,
        // then the original caret at the real width. Later placements must preserve user scroll.
        k->firstPlacement = false;
        HWND edit = k->editor;
        DWORD start = 0, end = 0;
        SendMessageW(edit, EM_GETSEL, (WPARAM)&start, (LPARAM)&end);
        SendMessageW(edit, EM_SETSEL, 0, 0);
        SendMessageW(edit, EM_SCROLLCARET, 0, 0);
        SendMessageW(edit, EM_SETSEL, start, end);
        SendMessageW(edit, EM_SCROLLCARET, 0, 0);
    }
    if (!k->editorHidden && !(GetWindowLongW(k->editor, GWL_STYLE) & WS_VISIBLE)) marki_win_show(k->editor, 1);
}
void marki_show_editor(void *window, int visible) {
    Kit *k = (Kit *)window;
    k->editorHidden = !visible;
    if (k->editor) marki_win_show(k->editor, visible);
}
void marki_select_all(void *window) {
    Kit *k = (Kit *)window;
    if (k->editor && !k->editorHidden && !marki_composing(k)) SendMessageW(k->editor, EM_SETSEL, 0, -1);
}
char *marki_end_edit(void *window) {
    Kit *k = (Kit *)window;
    HWND handle = k->editor;
    k->editor = nullptr;
    k->firstPlacement = false;
    return marki_win_end_edit(handle);
}

const char *marki_win_key(int vk) {
    static const char digits[][2] = {"0","1","2","3","4","5","6","7","8","9"};
    static const char letters[][2] = {"a","b","c","d","e","f","g","h","i","j","k","l","m",
                                      "n","o","p","q","r","s","t","u","v","w","x","y","z"};
    if (vk >= 'A' && vk <= 'Z') return letters[vk - 'A'];
    if (vk >= '0' && vk <= '9') return digits[vk - '0'];
    switch (vk) {
        case VK_RETURN: return "enter";
        case VK_ESCAPE: return "escape";
        case VK_TAB: return "tab";
        case VK_LEFT: return "left";
        case VK_RIGHT: return "right";
        case VK_UP: return "up";
        case VK_DOWN: return "down";
        case VK_HOME: return "home";
        case VK_END: return "end";
        case VK_PRIOR: return "pageUp";
        case VK_NEXT: return "pageDown";
        case VK_SPACE: return "space";
        case VK_DELETE: case VK_BACK: return "delete";
        case VK_F1: return "f1";
        case VK_F2: return "f2";
        case VK_F3: return "f3";
        case VK_F4: return "f4";
        case VK_F6: return "f6";
        case VK_F9: return "f9";
        case VK_F11: return "f11";
        case VK_OEM_2: return "/";
        case VK_OEM_5: return "\\";
        case VK_ADD: case VK_OEM_PLUS: return "+";
        case VK_SUBTRACT: case VK_OEM_MINUS: return "-";
        default: return nullptr;
    }
}

static bool clientPoint(Kit *k, POINT &p) {
    RECT client;
    return k->window && GetCursorPos(&p) && WindowFromPoint(p) == k->window &&
        ScreenToClient(k->window, &p) && GetClientRect(k->window, &client) && PtInRect(&client, p);
}

// Captured motion has no WM_SETCURSOR. Update the live cursor here as well, including
// when the layout changes below a stationary pointer. Never change the shared window class.
void marki_resize_cursor(void *window, int axis) {
    Kit *k = (Kit *)window;
    HCURSOR prior = k->resizeCursor;
    k->resizeCursor = axis ? LoadCursorW(nullptr, axis == MARKI_HORIZONTAL ? IDC_SIZEWE : IDC_SIZENS) : nullptr;
    if (!k->window) return;
    HWND capture = GetCapture();
    POINT p;
    if (capture ? capture != k->window : !clientPoint(k, p)) return;
    if (k->resizeCursor) SetCursor(k->resizeCursor);
    else if (prior && GetCursor() == prior) SetCursor(LoadCursorW(nullptr, IDC_ARROW));
}

static void releasePointer(Kit *k) {
    if (!k->releaseMessage) return;
    // ReleaseCapture sends WM_CAPTURECHANGED synchronously.
    k->releaseMessage = 0;
    if (GetCapture() == k->window) ReleaseCapture();
}

static void cancelPointer(Kit *k) {
    releasePointer(k);
    k->events.pointer(k->events.owner, MARKI_CANCEL, 0, 0, 0, 0, 0);
}

static bool key(Kit *k, HWND receiver, int vk, bool up) {
    bool ctrl = GetKeyState(VK_CONTROL) < 0;
    bool alt = GetKeyState(VK_MENU) < 0;
    if (!up && (marki_win_composing(k->editor) || (ctrl && alt))) return false;
    bool shift = GetKeyState(VK_SHIFT) < 0;
    if (!up && ctrl && (vk == 'W' || vk == 'Q')) {
        PostMessageW(k->window, WM_CLOSE, vk == 'Q' ? MARKI_QUIT : MARKI_CLOSE, 0);
        return true;
    }
    if (!up && receiver == k->editor && ctrl && vk == 'A') {
        SendMessageW(receiver, EM_SETSEL, 0, -1);
        return true;
    }
    const char *name = marki_win_key(vk);
    if (!name) return false;
    int flags = (ctrl ? MARKI_CTRL : 0) | (shift ? MARKI_SHIFT : 0) | (alt ? MARKI_ALT : 0);
    bool handled = k->events.key(k->events.owner, name, up ? flags | MARKI_KEY_UP : flags);
    if (handled && !up && vk == VK_ESCAPE) releasePointer(k);
    return handled;
}

// Keyboard navigation (F6) can publish a frame before the first system query.
static void *accessBinding(Kit *k) {
    if (!k->access && k->accessAction && k->window) {
        k->access = marki_win_access(k->window, k->accessOwner, k->accessAction);
        marki_win_access_place(k->access, 0, 0, 0, 0, k->scale);
    }
    return k->access;
}

static LRESULT CALLBACK message(HWND window, UINT msg, WPARAM wp, LPARAM lp) {
    Kit *k = (Kit *)GetWindowLongPtrW(window, GWLP_USERDATA);
    if (msg == WM_NCCREATE) {
        k = (Kit *)((CREATESTRUCTW *)lp)->lpCreateParams;
        k->window = window;
        SetWindowLongPtrW(window, GWLP_USERDATA, (LONG_PTR)k);
    }
    if (!k) return DefWindowProcW(window, msg, wp, lp);
    KitEvents &events = k->events;
    auto pointer = [&](int kind, int flags = 0) {
        events.pointer(events.owner, kind, GET_X_LPARAM(lp) / k->scale, GET_Y_LPARAM(lp) / k->scale, 0, 0, flags);
    };
    switch (msg) {
        case WM_DROPFILES:
            receiveFiles(k, (HDROP)wp);
            return 0;
        case WM_GETOBJECT: {
            if (!k->accessAction || !marki_win_access_request(lp)) break;
            if (auto result = marki_win_access_object(accessBinding(k), wp, lp)) return result;
            break;
        }
        case WM_TIMER:
            if (!k->target.timer || wp != k->target.timer || lp) break;
            [[fallthrough]];
        case WinTarget::resumeMessage:
            if (msg == WinTarget::resumeMessage && !k->target.watch) return 0;
            [[fallthrough]];
        case WM_PAINT: {
            PAINTSTRUCT ps;
            if (msg == WM_PAINT) BeginPaint(window, &ps);
            // Native child placement and modal calls can dispatch another WM_PAINT.
            if (k->target.painting) k->target.repaint = true;
            else {
                k->target.painting = true;
                if (msg == WM_PAINT) {
                    if (!k->hidden) draw(k, ps.rcPaint);
                } else {
                    const HRESULT hr = k->target.resume();
                    if (FAILED(hr)) failedDraw(k, hr);
                }
                k->target.painting = false;
                if (k->target.repaint) {
                    k->target.repaint = false;
                    marki_invalidate(k);
                }
            }
            if (msg == WM_PAINT) EndPaint(window, &ps);
            return 0;
        }
        case WM_ERASEBKGND: return 1;
        case WM_GETMINMAXINFO: {
            auto area = (MINMAXINFO *)lp;
            RECT box = {0, 0, (LONG)ceil(k->minWidth * k->scale), (LONG)ceil(k->minHeight * k->scale)};
            desktopDecorations(&box, (UINT)round(k->scale * 96.));
            area->ptMinTrackSize = {box.right - box.left, box.bottom - box.top};
            return 0;
        }
        case WM_SHOWWINDOW:
            if (wp && lp == SW_PARENTOPENING && k->hidden) return 0;
            k->target.invalidate();
            if (wp) marki_invalidate(k);
            break;
        case WM_MOVE:
            if (!k->target.monitor ||
                MonitorFromWindow(window, MONITOR_DEFAULTTONEAREST) == k->target.monitor) break;
            // Moving between outputs need not cause a DPI or client size change.
            [[fallthrough]];
        case WM_DISPLAYCHANGE:
            k->target.displayChanged();
            marki_invalidate(k);
            break;
        case WM_FONTCHANGE: case WM_SETTINGCHANGE:
            InterlockedIncrement64(&fontChanges);
            [[fallthrough]];
        case WM_SIZE: case WM_THEMECHANGED:
            k->target.invalidate();
            if (msg == WM_SIZE && wp == SIZE_MINIMIZED) cancelPointer(k);
            marki_invalidate(k);
            return 0;
        case WM_DPICHANGED: {
            k->target.displayChanged();
            k->scale = LOWORD(wp) / 96.;
            marki_win_access_place(k->access, 0, 0, 0, 0, k->scale);
            auto next = (RECT *)lp;
            SetWindowPos(window, nullptr, next->left, next->top, next->right - next->left,
                         next->bottom - next->top, SWP_NOZORDER | SWP_NOACTIVATE);
            marki_invalidate(k);
            return 0;
        }
        case WM_COMMAND:
            if ((HWND)lp == k->editor && HIWORD(wp) == EN_CHANGE) marki_win_changed(k->editor);
            break;
        case WM_CTLCOLOREDIT: case WM_CTLCOLORSTATIC:
            if ((HWND)lp == k->editor) return (LRESULT)marki_win_color(k->editor, (HDC)wp);
            break;
        case WM_CONTEXTMENU: {
            // Leave keyboard requests, the nonclient area and child EDIT menus with Windows.
            if ((HWND)wp != window || !k->context) break;
            POINT p = {GET_X_LPARAM(lp), GET_Y_LPARAM(lp)};
            RECT client;
            if ((p.x == -1 && p.y == -1) || !ScreenToClient(window, &p) ||
                !GetClientRect(window, &client) || !PtInRect(&client, p)) break;
            if (k->context(events.owner, p.x / k->scale, p.y / k->scale)) return 0;
            break;
        }
        case WM_LBUTTONDOWN: case WM_LBUTTONDBLCLK: case WM_MBUTTONDOWN: case WM_MBUTTONDBLCLK: {
            bool middle = msg == WM_MBUTTONDOWN || msg == WM_MBUTTONDBLCLK;
            SetCapture(window);
            k->releaseMessage = middle ? WM_MBUTTONUP : WM_LBUTTONUP;
            pointer(MARKI_PRESS, (wp & MK_SHIFT ? MARKI_SHIFT : 0) | (middle ? MARKI_MIDDLE : 0) |
                               (msg == WM_LBUTTONDBLCLK ? MARKI_DOUBLE : 0));
            return 0;
        }
        case WM_SETCURSOR: {
            // An EDIT or the native non-client border owns its own cursor.
            if ((HWND)wp != window || LOWORD(lp) != HTCLIENT) break;
            POINT p;
            if (!clientPoint(k, p)) break;
            events.pointer(events.owner, MARKI_CURSOR, p.x / k->scale, p.y / k->scale, 0, 0, 0);
            if (!k->resizeCursor) break;
            SetCursor(k->resizeCursor);
            return TRUE;
        }
        case WM_MOUSEMOVE: {
            TRACKMOUSEEVENT tracking = {sizeof(TRACKMOUSEEVENT), TME_LEAVE, window, 0};
            TrackMouseEvent(&tracking);
            pointer(MARKI_MOVE);
            return 0;
        }
        case WM_MOUSELEAVE:
            events.pointer(events.owner, MARKI_LEAVE, -1, -1, 0, 0, 0);
            return 0;
        case WM_LBUTTONUP: case WM_MBUTTONUP:
            if (msg != k->releaseMessage) return 0;
            releasePointer(k);
            pointer(MARKI_RELEASE, msg == WM_MBUTTONUP ? MARKI_MIDDLE : 0);
            return 0;
        case WM_CAPTURECHANGED:
            if (k->releaseMessage) cancelPointer(k);
            break;
        case WM_CANCELMODE:
            cancelPointer(k);
            break;
        case WM_KILLFOCUS:
            if (k->releaseMessage && (!k->editor || (HWND)wp != k->editor)) cancelPointer(k);
            break;
        case WM_ACTIVATE:
            if (LOWORD(wp) == WA_INACTIVE) {
                releasePointer(k);
                events.blur(events.owner);
            } else if (!HIWORD(wp) && k->editor && IsWindowVisible(k->editor) && !IsIconic(window)) {
                HWND input = k->editor;
                LRESULT result = DefWindowProcW(window, msg, wp, lp);
                if (GetFocus() == window && k->editor == input && IsWindowVisible(input) && !IsIconic(window))
                    SetFocus(input);
                return result;
            }
            break;
        case WM_MOUSEWHEEL: case WM_MOUSEHWHEEL: {
            POINT p = {GET_X_LPARAM(lp), GET_Y_LPARAM(lp)};
            ScreenToClient(window, &p);
            bool horizontal = msg == WM_MOUSEHWHEEL;
            bool zoom = !horizontal && (wp & MK_CONTROL);
            bool sideways = horizontal || (!zoom && (wp & MK_SHIFT));
            double by = GET_WHEEL_DELTA_WPARAM(wp) / (double)WHEEL_DELTA;
            if (!horizontal) by = -by;
            events.pointer(events.owner, MARKI_WHEEL, p.x/k->scale, p.y/k->scale,
                           sideways ? by : 0, sideways ? 0 : by, MARKI_STEPS | (zoom ? MARKI_CTRL : 0));
            return 0;
        }
        case WM_CLOSE:
            releasePointer(k);
            if (events.allow(events.owner, wp == MARKI_QUIT ? MARKI_QUIT : MARKI_CLOSE)) DestroyWindow(window);
            return 0;
        case WM_QUERYENDSESSION:
            releasePointer(k);
            return events.allow(events.owner, MARKI_SESSION_END);
        case WM_ENDSESSION: if (wp) DestroyWindow(window); return 0;
        case WM_DESTROY:
            k->ended = true;
            k->target.cancelWait();
            k->target.owner = nullptr;
            marki_access_bind(k, nullptr, nullptr);
            return 0;
        case WM_NCDESTROY:
            if (k->canvasInput) ImmAssociateContext(window, k->canvasInput);
            SetWindowLongPtrW(window, GWLP_USERDATA, 0);
            k->window = nullptr;
            if (k->childClosed) k->childClosed(events.owner);
            break;
    }
    return DefWindowProcW(window, msg, wp, lp);
}

// Do this before Window creates the dispatcher HWND, without changing the policy of embedding hosts.
void marki_prepare_window(void) {
    auto setDpi = (BOOL (WINAPI *)(HANDLE))GetProcAddress(GetModuleHandleW(L"user32"), "SetProcessDpiAwarenessContext");
    if (setDpi) setDpi((HANDLE)-4);
}

void *marki_create(const KitEvents *events, const char *id, const char *title, int width, int height, int min_w, int min_h) {
    HMODULE user = GetModuleHandleW(L"user32");
    auto systemDpi = (UINT (WINAPI *)())GetProcAddress(user, "GetDpiForSystem");
    Wide name(id);
    Wide caption(title);
    Kit *k = (Kit *)calloc(1, sizeof(Kit));
    if (!k) return nullptr;
    k->events = *events;
    k->target.forced = forceSoftwareRendering();
    if (!GetUserDefaultLocaleName(k->drawing.locale, LOCALE_NAME_MAX_LENGTH)) wcscpy(k->drawing.locale, L"en-US");
    k->scale = systemDpi ? systemDpi() / 96. : 1.;
    k->minWidth = min_w;
    k->minHeight = min_h;
    WNDCLASSW cls = {};
    cls.style = CS_HREDRAW | CS_VREDRAW | CS_DBLCLKS;
    cls.hInstance = GetModuleHandleW(nullptr);
    cls.hCursor = LoadCursorW(nullptr, IDC_ARROW);
    cls.hIcon = LoadIconW(cls.hInstance, MAKEINTRESOURCEW(1));
    cls.lpfnWndProc = message;
    cls.lpszClassName = name.text;
    // The root retains the registered class until its last child has been disposed.
    k->kind = RegisterClassW(&cls);
    WNDCLASSW existing = {};
    bool shared = !k->kind && GetLastError() == ERROR_CLASS_ALREADY_EXISTS &&
        GetClassInfoW(cls.hInstance, name.text, &existing) && existing.lpfnWndProc == message;
    RECT frame = {0, 0, (LONG)round(width * k->scale), (LONG)round(height * k->scale)};
    desktopDecorations(&frame, (UINT)round(k->scale * 96.));
    if ((!k->kind && !shared) || FAILED(D2D1CreateFactory(D2D1_FACTORY_TYPE_SINGLE_THREADED, &k->drawing.d2d)) ||
        FAILED(DWriteCreateFactory(DWRITE_FACTORY_TYPE_SHARED, __uuidof(IDWriteFactory), (IUnknown **)&k->drawing.write)) ||
        !CreateWindowExW(0, name.text, caption.text, WS_OVERLAPPEDWINDOW | WS_CLIPCHILDREN, CW_USEDEFAULT, CW_USEDEFAULT,
            frame.right - frame.left, frame.bottom - frame.top, nullptr, nullptr, cls.hInstance, k)) {
        marki_destroy(k);
        return nullptr;
    }
    // A focused canvas accepts commands, not text. Otherwise a Chinese IME can
    // consume letter shortcuts as VK_PROCESSKEY before the message loop sees them.
    // Only detach this owned HWND. EDITs and native children keep their own bindings.
    k->canvasInput = ImmAssociateContext(k->window, nullptr);
    auto windowDpi = (UINT (WINAPI *)(HWND))(void *)GetProcAddress(user, "GetDpiForWindow");
    // CW_USEDEFAULT may choose a different monitor from the system DPI source.
    UINT dpi = windowDpi ? windowDpi(k->window) : 0;
    if (dpi && k->scale != dpi / 96.) {
        k->scale = dpi / 96.;
        RECT actual = {0, 0, (LONG)round(width * k->scale), (LONG)round(height * k->scale)};
        desktopDecorations(&actual, dpi);
        SetWindowPos(k->window, nullptr, 0, 0, actual.right - actual.left, actual.bottom - actual.top,
            SWP_NOMOVE | SWP_NOZORDER | SWP_NOACTIVATE);
    }
    return k;
}

void marki_run(void *window) { marki_run_window(window, 1); }

void marki_run_window(void *window, int visible) {
    Kit *k = (Kit *)window;
    // Text services need the apartment before the first activation.
    enterApartment();
    k->hidden = !visible;
    if (visible) {
        ShowWindow(k->window, SW_SHOW);
        UpdateWindow(k->window);
    }
    MSG m;
    while (!k->ended && GetMessageW(&m, nullptr, 0, 0) > 0) {
        bool up = m.message == WM_KEYUP || m.message == WM_SYSKEYUP;
        if (m.hwnd && (up || m.message == WM_KEYDOWN || m.message == WM_SYSKEYDOWN)) {
            HWND root = GetAncestor(m.hwnd, GA_ROOT);
            if (root && (WNDPROC)GetClassLongPtrW(root, GCLP_WNDPROC) == message) {
                Kit *receiver = (Kit *)GetWindowLongPtrW(root, GWLP_USERDATA);
                if (receiver && (m.hwnd == receiver->window || m.hwnd == receiver->editor) &&
                    key(receiver, m.hwnd, (int)m.wParam, up)) continue;
            }
        }
        TranslateMessage(&m);
        DispatchMessageW(&m);
    }
}
void marki_destroy(void *window) {
    Kit *k = (Kit *)window;
    marki_access_bind(k, nullptr, nullptr);
    if (k->window) DestroyWindow(k->window);
    if (k->kind) UnregisterClassW(MAKEINTATOM(k->kind), GetModuleHandleW(nullptr));
    k->target.discard(k->drawing);
    release(k->drawing.d2d);
    release(k->drawing.write);
    free(k);
}
void marki_invalidate(void *window) {
    Kit *k = (Kit *)window;
    if (k->window) InvalidateRect(k->window, nullptr, FALSE);
}
void marki_close(void *window, int reason) {
    Kit *k = (Kit *)window;
    if (k->window) PostMessageW(k->window, WM_CLOSE, reason, 0);
}
void marki_hide(void *window) {
    Kit *k = (Kit *)window;
    if (!k->window) return;
    k->hidden = true;
    releasePointer(k);
    k->target.invalidate();
    ShowWindow(k->window, SW_HIDE);
}
int marki_window_focused(void *window) {
    Kit *k = (Kit *)window;
    return k->window && GetForegroundWindow() == k->window;
}
void marki_window_restore(void *window, int activate) {
    Kit *k = (Kit *)window;
    HWND hwnd = k->window;
    if (!hwnd) return;
    k->hidden = false;
    if (!IsWindowVisible(hwnd) || IsIconic(hwnd)) {
        // Showing in place preserves maximization and avoids the launcher's first ShowWindow override.
        k->target.displayChanged();
        if (IsIconic(hwnd)) ShowWindow(hwnd, SW_SHOWNOACTIVATE);
        else SetWindowPos(hwnd, nullptr, 0, 0, 0, 0,
            SWP_SHOWWINDOW | SWP_NOACTIVATE | SWP_NOMOVE | SWP_NOSIZE | SWP_NOZORDER);
        RedrawWindow(hwnd, nullptr, nullptr, RDW_INVALIDATE | RDW_UPDATENOW | RDW_ALLCHILDREN);
    }
    if (activate) SetForegroundWindow(hwnd);
}
int marki_copy(void *window, const char *value) {
    return marki_win_copy(((Kit *)window)->window, value);
}
int marki_win_copy(void *parent, const char *value) {
    Wide text(value, true);
    size_t n = sizeof(wchar_t) * (1 + wcslen(text.text));
    HGLOBAL transfer = GlobalAlloc(GMEM_MOVEABLE, n);
    if (!transfer) return 0;
    void *data = GlobalLock(transfer);
    if (!data) { GlobalFree(transfer); return 0; }
    memcpy(data, text.text, n);
    GlobalUnlock(transfer);
    BOOL ok = FALSE;
    if (OpenClipboard((HWND)parent)) {
        ok = EmptyClipboard() && SetClipboardData(CF_UNICODETEXT, transfer);
        CloseClipboard();
    }
    if (!ok) GlobalFree(transfer);
    return ok;
}
char *marki_paste(void *window) {
    Kit *k = (Kit *)window;
    if (!OpenClipboard(k->window)) return nullptr;
    HANDLE data = GetClipboardData(CF_UNICODETEXT);
    auto text = data ? (const wchar_t *)GlobalLock(data) : nullptr;
    char *result = nullptr;
    if (text) {
        const size_t limit = GlobalSize(data) / sizeof(wchar_t);
        if (wcsnlen(text, limit) < limit) result = utf8(text);
        GlobalUnlock(data);
    }
    CloseClipboard();
    return result;
}
// The shell checks the final name, including any extension it supplied. Do not rewrite it after Show.
char *marki_choose_save(void *window, const char *title, const char *name, const KitSaveType *types, int count,
                        int initial, const char *directory, int *selected_type,
                        const char *, const char *, const char *, const char *) {
    HWND parent = (HWND)window;
    HRESULT init = CoInitializeEx(nullptr, COINIT_APARTMENTTHREADED);
    IFileSaveDialog *dialog = nullptr;
    char *result = nullptr;
    if (SUCCEEDED(CoCreateInstance(CLSID_FileSaveDialog, nullptr, CLSCTX_INPROC_SERVER,
                                   IID_IFileSaveDialog, (void **)&dialog))) {
        DWORD flags = 0;
        HRESULT hr = dialog->GetOptions(&flags);
        if (SUCCEEDED(hr)) hr = dialog->SetOptions(flags | FOS_FORCEFILESYSTEM | FOS_NOCHANGEDIR |
            FOS_OVERWRITEPROMPT | FOS_PATHMUSTEXIST | (count ? FOS_STRICTFILETYPES : 0));
        if (SUCCEEDED(hr)) hr = dialog->SetTitle(Wide(title).text);
        if (directory && SUCCEEDED(hr)) {
            IShellItem *folder = nullptr;
            if (SUCCEEDED(SHCreateItemFromParsingName(Wide(directory).text, nullptr, IID_PPV_ARGS(&folder)))) {
                dialog->SetFolder(folder); // a hint only, never change the process working directory
                folder->Release();
            }
        }
        if (SUCCEEDED(hr)) hr = dialog->SetFileName(Wide(name).text);
        auto filters = (COMDLG_FILTERSPEC *)calloc(count, sizeof(COMDLG_FILTERSPEC));
        if (count && !filters) hr = E_OUTOFMEMORY;
        if (count && SUCCEEDED(hr)) {
            for (int i = 0; i < count; ++i) {
                Wide label(types[i].name), pattern(types[i].pattern);
                filters[i] = {label.text, pattern.text};
                label.text = pattern.text = nullptr;
            }
            hr = dialog->SetFileTypes(count, filters);
            if (SUCCEEDED(hr)) hr = dialog->SetFileTypeIndex(initial + 1);
            if (SUCCEEDED(hr)) hr = dialog->SetDefaultExtension(Wide(types[initial].extension).text);
        }
        IShellItem *item = nullptr;
        if (SUCCEEDED(hr) && SUCCEEDED(dialog->Show(parent)) && SUCCEEDED(dialog->GetResult(&item))) {
            UINT index = 0;
            if (count && SUCCEEDED(dialog->GetFileTypeIndex(&index)) && index >= 1 && index <= (UINT)count)
                *selected_type = (int)index - 1;
            PWSTR path = nullptr;
            if (SUCCEEDED(item->GetDisplayName(SIGDN_FILESYSPATH, &path))) {
                result = utf8(path);
                CoTaskMemFree(path);
            }
            item->Release();
        }
        dialog->Release();
        for (int i = 0; filters && i < count; ++i) {
            free((void *)filters[i].pszName);
            free((void *)filters[i].pszSpec);
        }
        free(filters);
    }
    if (SUCCEEDED(init)) CoUninitialize();
    return result;
}

void marki_dispose_paths(char **paths) {
    for (char **p = paths; *p; ++p) free(*p);
    free(paths);
}

template<class Items> static char **chosenPaths(Items *items) {
    DWORD count = 0;
    if (FAILED(items->GetCount(&count)) || !count || count > INT_MAX) return nullptr;
    char **paths = (char **)calloc((size_t)count + 1, sizeof(char *));
    if (!paths) return nullptr;
    for (DWORD i = 0; i < count; ++i) {
        IShellItem *item = nullptr;
        PWSTR path = nullptr;
        if (SUCCEEDED(items->GetItemAt(i, &item)) && item &&
            SUCCEEDED(item->GetDisplayName(SIGDN_FILESYSPATH, &path)) && path && *path)
            paths[i] = utf8(path);
        CoTaskMemFree(path);
        release(item);
        if (!paths[i]) {
            marki_dispose_paths(paths);
            return nullptr;
        }
    }
    return paths;
}

char **marki_choose(void *window, const char *title, int directory, int multiple, const char *, const char *) {
    Kit *k = (Kit *)window;
    Wide caption(title);
    HRESULT init = CoInitializeEx(nullptr, COINIT_APARTMENTTHREADED);
    IFileOpenDialog *dialog = nullptr;
    char **paths = nullptr;
    if (SUCCEEDED(CoCreateInstance(CLSID_FileOpenDialog, nullptr, CLSCTX_INPROC_SERVER,
                                   IID_IFileOpenDialog, (void **)&dialog))) {
        DWORD flags = 0;
        IShellItemArray *items = nullptr;
        if (SUCCEEDED(dialog->GetOptions(&flags))) {
            flags |= FOS_FORCEFILESYSTEM | FOS_NOCHANGEDIR | FOS_PATHMUSTEXIST | FOS_FILEMUSTEXIST;
            if (directory) flags |= FOS_PICKFOLDERS;
            if (multiple) flags |= FOS_ALLOWMULTISELECT;
            if (SUCCEEDED(dialog->SetTitle(caption.text)) && SUCCEEDED(dialog->SetOptions(flags)) &&
                SUCCEEDED(dialog->Show(k->window)) && SUCCEEDED(dialog->GetResults(&items)))
                paths = chosenPaths(items);
        }
        release(items);
        dialog->Release();
    }
    if (SUCCEEDED(init)) CoUninitialize();
    return paths;
}
int marki_confirm(void *window, const char *message, const char *accept, const char *cancel) {
    Kit *k = (Kit *)window;
    Wide text(message), yes(accept), no(cancel);
    TASKDIALOG_BUTTON buttons[] = {{IDCANCEL, no.text}, {IDOK, yes.text}};
    TASKDIALOGCONFIG dialog = {};
    dialog.cbSize = sizeof(dialog);
    dialog.hwndParent = k->window;
    dialog.pszContent = text.text;
    dialog.dwFlags = TDF_ALLOW_DIALOG_CANCELLATION;
    dialog.pButtons = buttons;
    dialog.cButtons = 2;
    dialog.nDefaultButton = IDCANCEL;
    int answer = IDCANCEL;
    auto show = (HRESULT (WINAPI *)(const TASKDIALOGCONFIG *, int *, int *, BOOL *))
        GetProcAddress(GetModuleHandleW(L"comctl32"), "TaskDialogIndirect");
    if (show && SUCCEEDED(show(&dialog, &answer, nullptr, nullptr))) return answer == IDOK;
    return MessageBoxW(k->window, text.text, nullptr, MB_OKCANCEL | MB_DEFBUTTON2) == IDOK;
}

void marki_access_bind(void *window, void *owner, KitAccessAction callback) {
    Kit *k = (Kit *)window;
    void *old = k->access;
    k->access = nullptr;
    k->accessOwner = owner;
    k->accessAction = callback;
    marki_win_access_close(old);
}

void marki_access_update(void *window, const KitAccessNode *nodes, int count, long long focus) {
    marki_win_access_update(accessBinding((Kit *)window), nodes, count, focus);
}

#include "winAccess.h"

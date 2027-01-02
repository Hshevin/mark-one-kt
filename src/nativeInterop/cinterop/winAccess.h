#pragma once
// Included by win32.cpp. The Kotlin/Native MinGW sysroot has IRawElementProviderSimple
// and property IDs, but lacks the fragment and pattern interfaces and the UIA import lib.
#include <uiautomation.h>
#include <stdio.h>
#include <string.h>

#ifndef __IRawElementProviderFragment_INTERFACE_DEFINED__
// Windows SDK UIAutomationCore.idl. These are independent IUnknown interfaces.
enum NavigateDirection { NavigateDirection_Parent, NavigateDirection_NextSibling,
    NavigateDirection_PreviousSibling, NavigateDirection_FirstChild, NavigateDirection_LastChild };
enum ToggleState { ToggleState_Off, ToggleState_On, ToggleState_Indeterminate };
struct UiaRect { double left, top, width, height; };
struct IRawElementProviderFragmentRoot;
struct IRawElementProviderFragment : IUnknown {
    virtual HRESULT STDMETHODCALLTYPE Navigate(NavigateDirection, IRawElementProviderFragment **) = 0;
    virtual HRESULT STDMETHODCALLTYPE GetRuntimeId(SAFEARRAY **) = 0;
    virtual HRESULT STDMETHODCALLTYPE get_BoundingRectangle(UiaRect *) = 0;
    virtual HRESULT STDMETHODCALLTYPE GetEmbeddedFragmentRoots(SAFEARRAY **) = 0;
    virtual HRESULT STDMETHODCALLTYPE SetFocus() = 0;
    virtual HRESULT STDMETHODCALLTYPE get_FragmentRoot(IRawElementProviderFragmentRoot **) = 0;
};
__CRT_UUID_DECL(IRawElementProviderFragment,0xf7063da8,0x8359,0x439c,0x92,0x97,0xbb,0xc5,0x29,0x9a,0x7d,0x87)
struct IRawElementProviderFragmentRoot : IUnknown {
    virtual HRESULT STDMETHODCALLTYPE ElementProviderFromPoint(double, double, IRawElementProviderFragment **) = 0;
    virtual HRESULT STDMETHODCALLTYPE GetFocus(IRawElementProviderFragment **) = 0;
};
__CRT_UUID_DECL(IRawElementProviderFragmentRoot,0x620ce2a5,0xab8f,0x40a9,0x86,0xcb,0xde,0x3c,0x75,0x59,0x9b,0x58)
struct IInvokeProvider : IUnknown { virtual HRESULT STDMETHODCALLTYPE Invoke() = 0; };
__CRT_UUID_DECL(IInvokeProvider,0x54fcb24b,0xe18e,0x47a2,0xb4,0xd3,0xec,0xcb,0xe7,0x75,0x99,0xa2)
struct IToggleProvider : IUnknown {
    virtual HRESULT STDMETHODCALLTYPE Toggle() = 0;
    virtual HRESULT STDMETHODCALLTYPE get_ToggleState(ToggleState *) = 0;
};
__CRT_UUID_DECL(IToggleProvider,0x56d00bd0,0xc4f4,0x433c,0xa8,0x36,0x1a,0x52,0xa5,0x7e,0x08,0x92)
struct ISelectionProvider : IUnknown {
    virtual HRESULT STDMETHODCALLTYPE GetSelection(SAFEARRAY **) = 0;
    virtual HRESULT STDMETHODCALLTYPE get_CanSelectMultiple(BOOL *) = 0;
    virtual HRESULT STDMETHODCALLTYPE get_IsSelectionRequired(BOOL *) = 0;
};
__CRT_UUID_DECL(ISelectionProvider,0xfb8b03af,0x3bdf,0x48d4,0xbd,0x36,0x1a,0x65,0x79,0x3b,0xe1,0x68)
struct ISelectionItemProvider : IUnknown {
    virtual HRESULT STDMETHODCALLTYPE Select() = 0;
    virtual HRESULT STDMETHODCALLTYPE AddToSelection() = 0;
    virtual HRESULT STDMETHODCALLTYPE RemoveFromSelection() = 0;
    virtual HRESULT STDMETHODCALLTYPE get_IsSelected(BOOL *) = 0;
    virtual HRESULT STDMETHODCALLTYPE get_SelectionContainer(IRawElementProviderSimple **) = 0;
};
__CRT_UUID_DECL(ISelectionItemProvider,0x2acad808,0xb2d4,0x452d,0xa4,0x07,0x91,0xff,0x1a,0xd1,0x67,0xb2)
struct IValueProvider : IUnknown {
    virtual HRESULT STDMETHODCALLTYPE SetValue(LPCWSTR) = 0;
    virtual HRESULT STDMETHODCALLTYPE get_Value(BSTR *) = 0;
    virtual HRESULT STDMETHODCALLTYPE get_IsReadOnly(BOOL *) = 0;
};
__CRT_UUID_DECL(IValueProvider,0xc7935180,0x6fb3,0x4201,0xb1,0x74,0x7d,0xf7,0x3a,0xdb,0xf6,0x4a)
struct IRangeValueProvider : IUnknown {
    virtual HRESULT STDMETHODCALLTYPE SetValue(double) = 0;
    virtual HRESULT STDMETHODCALLTYPE get_Value(double *) = 0;
    virtual HRESULT STDMETHODCALLTYPE get_IsReadOnly(BOOL *) = 0;
    virtual HRESULT STDMETHODCALLTYPE get_Maximum(double *) = 0;
    virtual HRESULT STDMETHODCALLTYPE get_Minimum(double *) = 0;
    virtual HRESULT STDMETHODCALLTYPE get_LargeChange(double *) = 0;
    virtual HRESULT STDMETHODCALLTYPE get_SmallChange(double *) = 0;
};
__CRT_UUID_DECL(IRangeValueProvider,0x36dc7aef,0x33e6,0x4691,0xaf,0xe1,0x2b,0xe7,0x27,0x4b,0x3d,0x33)
struct IScrollItemProvider : IUnknown { virtual HRESULT STDMETHODCALLTYPE ScrollIntoView() = 0; };
__CRT_UUID_DECL(IScrollItemProvider,0x2360c714,0x4bf1,0x4b26,0xba,0x65,0x9b,0x21,0x31,0x61,0x27,0xeb)
#endif

namespace WinUia {
using Simple = IRawElementProviderSimple;
using Fragment = IRawElementProviderFragment;
using Root = IRawElementProviderFragmentRoot;
constexpr HRESULT unavailable = (HRESULT)UIA_E_ELEMENTNOTAVAILABLE;
constexpr HRESULT invalid = (HRESULT)UIA_E_INVALIDOPERATION;
constexpr HRESULT disabled = (HRESULT)UIA_E_ELEMENTNOTENABLED;

// The DLL stays loaded while COM can hold a reference, including after the last HWND closes.
struct Api {
    decltype(UiaReturnRawElementProvider) *publish;
    decltype(UiaHostProviderFromHwnd) *host;
    decltype(UiaRaiseAutomationEvent) *event;
    BOOL (WINAPI *listening)();
    HRESULT (WINAPI *structure)(Simple *, int, int *, int);
    HRESULT (WINAPI *property)(Simple *, PROPERTYID, VARIANT, VARIANT);
    HRESULT (WINAPI *disconnect)(Simple *);
    UINT wake;

    template<class T> static void resolve(HMODULE dll, T &fn, const char *name) {
        FARPROC p = GetProcAddress(dll, name);
        static_assert(sizeof(p) == sizeof(fn), "Unsupported function pointer");
        memcpy(&fn, &p, sizeof(p));
    }
    static BOOL CALLBACK init(PINIT_ONCE, void *data, void **) {
        auto &api = *(Api *)data;
        HMODULE dll = LoadLibraryExW(L"UIAutomationCore.dll", nullptr, LOAD_LIBRARY_SEARCH_SYSTEM32);
        if (dll) {
            resolve(dll, api.publish, "UiaReturnRawElementProvider");
            resolve(dll, api.host, "UiaHostProviderFromHwnd");
            resolve(dll, api.event, "UiaRaiseAutomationEvent");
            resolve(dll, api.listening, "UiaClientsAreListening");
            resolve(dll, api.structure, "UiaRaiseStructureChangedEvent");
            resolve(dll, api.property, "UiaRaiseAutomationPropertyChangedEvent");
            resolve(dll, api.disconnect, "UiaDisconnectProvider");
            api.wake = RegisterWindowMessageW(L"MarkI.UIAutomation");
        }
        return TRUE;
    }
    bool load() {
        static INIT_ONCE once = INIT_ONCE_STATIC_INIT;
        return InitOnceExecuteOnce(&once, init, this, nullptr) && publish && host && wake;
    }
    bool subscribed() const { return listening && listening(); }
};
static Api api;
static LONG generation;

struct Heap {
    static void *operator new(size_t size) {
        void *p = malloc(size);
        if (!p) abort();
        return p;
    }
    static void operator delete(void *p) { free(p); }
};

struct Element;
struct Node : KitAccessNode {
    Element *provider;
};

struct Frame : Heap {
    LONG refs = 1;
    Node *nodes;
    int count = 0;
    long long focus;
    Frame(class Tree *tree, const Frame *old, const KitAccessNode *items, int length, long long focused);
    ~Frame();
    void retain() { InterlockedIncrement(&refs); }
    void drop() { if (!InterlockedDecrement(&refs)) delete this; }
    const Node *find(long long serial) const {
        for (int i = 0; i < count; ++i) if (nodes[i].serial == serial) return &nodes[i];
        return nullptr;
    }
    void notify(const Frame &old) const;
};

struct Request : Heap {
    Request *next = nullptr;
    Element *target;
    int action;
    char *value;
    Request(Element *provider, int act, const char *text);
    ~Request();
};

struct Viewport {
    double x, y, w, h, scale;
};

class Tree : public Heap {
    LONG refs = 1;
    SRWLOCK lock = SRWLOCK_INIT;
    Frame *frame;
    Viewport view = {0,0,0,0,1};
    Request *head = nullptr, *tail = nullptr;
    // These two fields are only read and cleared on the window thread.
    void *owner;
    KitAccessAction callback;
    bool enabled = false;
    void dispatch();
    friend struct Read;
public:
    const HWND hwnd;
    const DWORD thread;
    const LONG id;
    Tree(HWND parent, void *context, KitAccessAction action)
        : owner(context), callback(action), hwnd(parent), thread(GetCurrentThreadId()),
          id(InterlockedIncrement(&generation)) {
        frame = new Frame(this, nullptr, nullptr, 0, 0);
    }
    void retain() { InterlockedIncrement(&refs); }
    void drop() { if (!InterlockedDecrement(&refs)) delete this; }
    void place(Viewport at) {
        AcquireSRWLockExclusive(&lock);
        view = at;
        ReleaseSRWLockExclusive(&lock);
    }
    bool focused() const {
        GUITHREADINFO info = {};
        info.cbSize = sizeof(info);
        return GetGUIThreadInfo(thread, &info) && info.hwndFocus == hwnd && !IsIconic(hwnd);
    }
    void update(const KitAccessNode *items, int count, long long focus);
    HRESULT post(Element *target, int action, const char *text);
    void disconnect();
    bool bind();
    Simple *provider();
    static LRESULT CALLBACK message(HWND, UINT, WPARAM, LPARAM, UINT_PTR, DWORD_PTR);
};

// Pin one immutable frame under the lock. None of the UIA, COM or Kotlin calls holds it.
struct Read {
    Frame *frame;
    Viewport view;
    explicit Read(Tree *tree) {
        AcquireSRWLockShared(&tree->lock);
        frame = tree->frame;
        if (frame) frame->retain();
        view = tree->view;
        ReleaseSRWLockShared(&tree->lock);
    }
    ~Read() { if (frame) frame->drop(); }
    const Node *node(const Element *element) const;
    UiaRect bounds(HWND hwnd, const Node &item) const;
};

template<class Interface>
static HRESULT give(Interface **out, Element *element) {
    *out = element;
    if (*out) (*out)->AddRef();
    return S_OK;
}

struct Element final : Simple, Fragment, Root, IInvokeProvider, IToggleProvider,
                       ISelectionProvider, ISelectionItemProvider, IValueProvider,
                       IRangeValueProvider, IScrollItemProvider, Heap {
    LONG refs = 1;
    Tree *const tree;
    const long long serial;
    Element(Tree *owner, long long key) : tree(owner), serial(key) { tree->retain(); }
    ~Element() { tree->drop(); }
    ULONG STDMETHODCALLTYPE AddRef() override { return InterlockedIncrement(&refs); }
    ULONG STDMETHODCALLTYPE Release() override {
        ULONG left = InterlockedDecrement(&refs);
        if (!left) delete this;
        return left;
    }
    HRESULT STDMETHODCALLTYPE QueryInterface(REFIID iid, void **out) override;
    HRESULT STDMETHODCALLTYPE get_ProviderOptions(ProviderOptions *out) override;
    HRESULT STDMETHODCALLTYPE GetPatternProvider(PATTERNID kind, IUnknown **out) override;
    HRESULT STDMETHODCALLTYPE GetPropertyValue(PROPERTYID id, VARIANT *out) override;
    HRESULT STDMETHODCALLTYPE get_HostRawElementProvider(Simple **out) override;
    HRESULT STDMETHODCALLTYPE Navigate(NavigateDirection direction, Fragment **out) override;
    HRESULT STDMETHODCALLTYPE GetRuntimeId(SAFEARRAY **out) override;
    HRESULT STDMETHODCALLTYPE get_BoundingRectangle(UiaRect *out) override;
    HRESULT STDMETHODCALLTYPE GetEmbeddedFragmentRoots(SAFEARRAY **out) override;
    HRESULT STDMETHODCALLTYPE SetFocus() override { return tree->post(this, MARKI_ACT_FOCUS, nullptr); }
    HRESULT STDMETHODCALLTYPE get_FragmentRoot(Root **out) override;
    HRESULT STDMETHODCALLTYPE ElementProviderFromPoint(double x, double y, Fragment **out) override;
    HRESULT STDMETHODCALLTYPE GetFocus(Fragment **out) override;
    HRESULT STDMETHODCALLTYPE Invoke() override;
    HRESULT STDMETHODCALLTYPE Toggle() override { return tree->post(this, MARKI_ACT_PRESS, nullptr); }
    HRESULT STDMETHODCALLTYPE get_ToggleState(ToggleState *out) override;
    HRESULT STDMETHODCALLTYPE GetSelection(SAFEARRAY **out) override;
    HRESULT STDMETHODCALLTYPE get_CanSelectMultiple(BOOL *out) override;
    HRESULT STDMETHODCALLTYPE get_IsSelectionRequired(BOOL *out) override;
    HRESULT STDMETHODCALLTYPE Select() override;
    HRESULT STDMETHODCALLTYPE AddToSelection() override;
    HRESULT STDMETHODCALLTYPE RemoveFromSelection() override;
    HRESULT STDMETHODCALLTYPE get_IsSelected(BOOL *out) override;
    HRESULT STDMETHODCALLTYPE get_SelectionContainer(Simple **out) override;
    HRESULT STDMETHODCALLTYPE SetValue(LPCWSTR text) override;
    HRESULT STDMETHODCALLTYPE SetValue(double value) override;
    HRESULT STDMETHODCALLTYPE get_Value(BSTR *out) override;
    HRESULT STDMETHODCALLTYPE get_Value(double *out) override;
    HRESULT STDMETHODCALLTYPE get_IsReadOnly(BOOL *out) override;
    HRESULT STDMETHODCALLTYPE get_Maximum(double *out) override;
    HRESULT STDMETHODCALLTYPE get_Minimum(double *out) override;
    HRESULT STDMETHODCALLTYPE get_LargeChange(double *out) override;
    HRESULT STDMETHODCALLTYPE get_SmallChange(double *out) override;
    HRESULT STDMETHODCALLTYPE ScrollIntoView() override { return tree->post(this, MARKI_ACT_REVEAL, nullptr); }
};

const Node *Read::node(const Element *element) const {
    const Node *item = frame ? frame->find(element->serial) : nullptr;
    return item && item->provider == element ? item : nullptr;
}

static char *copy(const char *s) {
    if (!s) return nullptr;
    char *text = _strdup(s);
    if (!text) abort();
    return text;
}

Frame::Frame(Tree *tree, const Frame *old, const KitAccessNode *items, int length, long long focused)
    : focus(focused) {
    nodes = (Node *)calloc((size_t)length + 1, sizeof(Node));
    if (!nodes) abort();
    for (int i = -1; i < length; ++i) {
        // A native EDIT is already a child of the default HWND provider.
        if (i >= 0 && items[i].native_editor) continue;
        Node &n = nodes[count++];
        if (i < 0) n.enabled = 1;
        else {
            static_cast<KitAccessNode &>(n) = items[i];
            n.name = copy(n.name);
            n.value = n.password ? nullptr : copy(n.value);
            n.hint = copy(n.hint);
        }
        const Node *previous = old ? old->find(n.serial) : nullptr;
        if (previous) {
            n.provider = previous->provider;
            n.provider->AddRef();
        } else n.provider = new Element(tree, n.serial);
    }
    if (!find(focus)) focus = 0;
}
Frame::~Frame() {
    for (int i = 0; i < count; ++i) {
        Node &n = nodes[i];
        n.provider->Release();
        free((void *)n.name);
        free((void *)n.value);
        free((void *)n.hint);
    }
    free(nodes);
}

Request::Request(Element *provider, int act, const char *text)
    : target(provider), action(act), value(copy(text)) { target->AddRef(); }
Request::~Request() {
    target->Release();
    if (value) {
        SecureZeroMemory(value, strlen(value));
        free(value);
    }
}

static bool can(const Node &item, int action) {
    if (!item.serial) return action == MARKI_ACT_FOCUS;
    return MARKI_CAN(&item, action) && !(action == MARKI_ACT_SET_TEXT && item.read_only);
}

// Only the wake-up and a generation number cross the window procedure. Neither a client nor
// a message sent to a recycled HWND can supply a pointer or choose an action.
HRESULT Tree::post(Element *target, int action, const char *text) {
    HRESULT result = unavailable;
    auto request = new Request(target, action, text);
    AcquireSRWLockExclusive(&lock);
    const Node *item = frame ? frame->find(target->serial) : nullptr;
    if (item && item->provider == target) {
        if (!item->enabled) result = disabled;
        else if (!can(*item, action)) result = invalid;
        else if (!PostMessageW(hwnd, api.wake, (WPARAM)id, 0)) result = E_FAIL;
        else {
            if (tail) tail->next = request;
            else head = request;
            tail = request;
            result = S_OK;
        }
    }
    ReleaseSRWLockExclusive(&lock);
    if (FAILED(result)) delete request;
    return result;
}

void Tree::dispatch() {
    AcquireSRWLockExclusive(&lock);
    Request *request = head;
    if (request) {
        head = request->next;
        if (!head) tail = nullptr;
    }
    ReleaseSRWLockExclusive(&lock);
    if (!request) return;
    Read current(this);
    auto item = current.node(request->target);
    if (item && item->enabled && can(*item, request->action) && IsWindowEnabled(hwnd) &&
        !IsIconic(hwnd) && !marki_win_composing(GetFocus())) {
        if (!item->serial) SetFocus(hwnd);
        else {
            // A callback may synchronously replace the frame, hide this tab or close its HWND.
            if (request->action == MARKI_ACT_FOCUS && GetActiveWindow() == hwnd && !GetFocus()) SetFocus(hwnd);
            if (callback && callback(owner, item->serial, request->action, request->value) &&
                request->action == MARKI_ACT_PRESS && Read(this).node(request->target) && api.event && api.subscribed())
                api.event(request->target, 20009 /* Invoke_Invoked */);
        }
    }
    delete request;
}

LRESULT CALLBACK Tree::message(HWND hwnd, UINT msg, WPARAM w, LPARAM l, UINT_PTR, DWORD_PTR ref) {
    auto tree = (Tree *)ref;
    bool wake = msg == api.wake && w == (WPARAM)tree->id && !l;
    if (wake || msg == WM_DESTROY || msg == WM_SETFOCUS) {
        tree->retain();
        if (wake) tree->dispatch();
        else if (msg == WM_DESTROY) tree->disconnect();
        else {
            Read current(tree);
            if (current.frame && current.frame->focus && api.event && api.subscribed())
                api.event(current.frame->find(current.frame->focus)->provider, 20005 /* AutomationFocusChanged */);
        }
        tree->drop();
        if (wake) return 0;
    }
    return DefSubclassProc(hwnd, msg, w, l);
}

bool Tree::bind() {
    enterApartment();
    return SetWindowSubclass(hwnd, message, (UINT_PTR)this, (DWORD_PTR)this);
}

Simple *Tree::provider() {
    if (!enabled && callback) {
        enabled = true;
        callback(owner, 0, MARKI_ACT_ENABLE, nullptr);
    }
    Read current(this);
    if (!current.frame) return nullptr;
    auto root = current.frame->nodes[0].provider;
    root->AddRef();
    return root;
}

void Tree::update(const KitAccessNode *items, int count, long long focus) {
    // Only the window thread publishes or disconnects. Transfer its old frame reference
    // to this call, and keep both frames alive across reentrant UIA notifications.
    Frame *old = frame;
    if (!old) return;
    auto next = new Frame(this, old, items, count, focus);
    AcquireSRWLockExclusive(&lock);
    frame = next;
    next->retain();
    ReleaseSRWLockExclusive(&lock);
    if (enabled) next->notify(*old);
    old->drop();
    next->drop();
}

static void forget(Simple *provider) {
    // Outbound COM during a synchronous SendMessage is forbidden. The frame has already
    // been detached, so outstanding references will still get UIA_E_ELEMENTNOTAVAILABLE.
    if (api.disconnect && !(InSendMessageEx(nullptr) & ISMEX_SEND)) api.disconnect(provider);
}

void Tree::disconnect() {
    AcquireSRWLockExclusive(&lock);
    Frame *retired = frame;
    frame = nullptr;
    Request *waiting = head;
    head = tail = nullptr;
    ReleaseSRWLockExclusive(&lock);
    if (!retired) return;
    callback = nullptr;
    owner = nullptr;
    RemoveWindowSubclass(hwnd, message, (UINT_PTR)this);
    while (waiting) {
        auto next = waiting->next;
        delete waiting;
        waiting = next;
    }
    if (enabled) {
        api.publish(hwnd, 0, 0, nullptr);
        for (int i = retired->count - 1; i >= 0; --i) forget(retired->nodes[i].provider);
    }
    retired->drop();
}

UiaRect Read::bounds(HWND hwnd, const Node &item) const {
    POINT origin = {};
    RECT client = {};
    if (!ClientToScreen(hwnd, &origin) || !GetClientRect(hwnd, &client) || IsIconic(hwnd)) return {};
    if (!item.serial) return {(double)origin.x, (double)origin.y, (double)client.right, (double)client.bottom};
    if (item.offscreen || item.w <= 0 || item.h <= 0) return {};
    const double scale = view.scale;
    double left = fmax(0, round((view.x + fmax(item.x, 0)) * scale));
    double top = fmax(0, round((view.y + fmax(item.y, 0)) * scale));
    double right = fmin(client.right, round((view.x + (view.w > 0 ? fmin(item.x + item.w, view.w) : item.x + item.w)) * scale));
    double bottom = fmin(client.bottom, round((view.y + (view.h > 0 ? fmin(item.y + item.h, view.h) : item.y + item.h)) * scale));
    if (right <= left || bottom <= top) return {};
    return {origin.x + left, origin.y + top, right - left, bottom - top};
}

// UIA_ControlTypeIds in Windows SDK UIAutomationClient.idl.
static int controlType(int role) {
    switch (role) {
        case MARKI_ROLE_BUTTON:      return 50000;
        case MARKI_ROLE_CHECK_BOX:   return 50002;
        case MARKI_ROLE_FIELD:       return 50004;
        case MARKI_ROLE_ITEM:        return 50007;
        case MARKI_ROLE_LIST:        return 50008;
        case MARKI_ROLE_MENU:        return 50009;
        case MARKI_ROLE_MENU_ITEM:   return 50011;
        case MARKI_ROLE_PROGRESS:    return 50012;
        case MARKI_ROLE_SCROLL_BAR:  return 50014;
        case MARKI_ROLE_SLIDER:      return 50015;
        case MARKI_ROLE_STATUS:      return 50017;
        case MARKI_ROLE_TEXT:        return 50020;
        case MARKI_ROLE_GROUP:       return 50026;
        case MARKI_ROLE_SPLITTER:
        case MARKI_ROLE_DRAG_HANDLE: return 50027;
        default:                   return 50025;
    }
}

enum Pattern { InvokeId = 10000, SelectionId = 10001, ValueId = 10002, RangeId = 10003,
               SelectionItemId = 10010, ToggleId = 10015, ScrollItemId = 10017 };
static bool supports(const Node &item, int kind) {
    switch (kind) {
        case InvokeId: return can(item, MARKI_ACT_PRESS) || can(item, MARKI_ACT_DISMISS);
        case ToggleId: return item.role == MARKI_ROLE_CHECK_BOX;
        case SelectionId: return item.role == MARKI_ROLE_LIST;
        case SelectionItemId: return item.role == MARKI_ROLE_ITEM;
        case ValueId: return item.role == MARKI_ROLE_FIELD;
        case RangeId: return item.role == MARKI_ROLE_SCROLL_BAR || item.role == MARKI_ROLE_SPLITTER ||
                             item.role == MARKI_ROLE_SLIDER ||
                             (item.role == MARKI_ROLE_PROGRESS && item.maximum > item.minimum);
        case ScrollItemId: return can(item, MARKI_ACT_REVEAL);
        default: return false;
    }
}

HRESULT Element::QueryInterface(REFIID iid, void **out) {
    if (!out) return E_POINTER;
    *out = nullptr;
    if (iid == __uuidof(IUnknown) || iid == __uuidof(Simple)) *out = static_cast<Simple *>(this);
    else if (iid == __uuidof(Fragment)) *out = static_cast<Fragment *>(this);
    else if (iid == __uuidof(Root) && !serial) *out = static_cast<Root *>(this);
    else if (iid == __uuidof(IInvokeProvider)) *out = static_cast<IInvokeProvider *>(this);
    else if (iid == __uuidof(ISelectionProvider)) *out = static_cast<ISelectionProvider *>(this);
    else if (iid == __uuidof(ISelectionItemProvider)) *out = static_cast<ISelectionItemProvider *>(this);
    else if (iid == __uuidof(IToggleProvider)) *out = static_cast<IToggleProvider *>(this);
    else if (iid == __uuidof(IValueProvider)) *out = static_cast<IValueProvider *>(this);
    else if (iid == __uuidof(IRangeValueProvider)) *out = static_cast<IRangeValueProvider *>(this);
    else if (iid == __uuidof(IScrollItemProvider)) *out = static_cast<IScrollItemProvider *>(this);
    else return E_NOINTERFACE;
    AddRef();
    return S_OK;
}

HRESULT Element::get_ProviderOptions(ProviderOptions *out) {
    if (!out) return E_POINTER;
    *out = (ProviderOptions)(ProviderOptions_ServerSideProvider | ProviderOptions_UseComThreading);
    return Read(tree).node(this) ? S_OK : unavailable;
}

HRESULT Element::GetPatternProvider(PATTERNID kind, IUnknown **out) {
    if (!out) return E_POINTER;
    *out = nullptr;
    Read current(tree);
    auto item = current.node(this);
    if (!item) return unavailable;
    if (!supports(*item, kind)) return S_OK;
    switch (kind) {
        case InvokeId: *out = static_cast<IInvokeProvider *>(this); break;
        case SelectionId: *out = static_cast<ISelectionProvider *>(this); break;
        case SelectionItemId: *out = static_cast<ISelectionItemProvider *>(this); break;
        case ToggleId: *out = static_cast<IToggleProvider *>(this); break;
        case ValueId: *out = static_cast<IValueProvider *>(this); break;
        case RangeId: *out = static_cast<IRangeValueProvider *>(this); break;
        case ScrollItemId: *out = static_cast<IScrollItemProvider *>(this); break;
    }
    if (*out) AddRef();
    return S_OK;
}

static VARIANT boolean(bool value) {
    VARIANT v = {};
    v.vt = VT_BOOL;
    v.boolVal = value ? VARIANT_TRUE : VARIANT_FALSE;
    return v;
}
static VARIANT integer(int value) {
    VARIANT v = {};
    v.vt = VT_I4;
    v.lVal = value;
    return v;
}
static VARIANT number(double value) {
    VARIANT v = {};
    v.vt = VT_R8;
    v.dblVal = value;
    return v;
}
static VARIANT label(const char *value) {
    VARIANT v = {};
    if (value) {
        v.vt = VT_BSTR;
        v.bstrVal = SysAllocString(Wide(value).text);
    }
    return v;
}

static bool immutable(const Node &item) {
    return item.read_only || !can(item, supports(item, RangeId) ? MARKI_ACT_SET_VALUE : MARKI_ACT_SET_TEXT);
}

HRESULT Element::GetPropertyValue(PROPERTYID id, VARIANT *out) {
    if (!out) return E_POINTER;
    VariantInit(out);
    Read current(tree);
    auto item = current.node(this);
    if (!item) return unavailable;
    // Keep the caption, native children, HWND and window patterns from the Win32 host.
    if (id == UIA_HasKeyboardFocusPropertyId) {
        *out = boolean(current.frame->focus == serial && tree->focused());
        return S_OK;
    }
    if (!serial) return S_OK;
    switch (id) {
        case UIA_ControlTypePropertyId: *out = integer(controlType(item->role)); break;
        case UIA_AutomationIdPropertyId: {
            char name[64];
            snprintf(name, sizeof(name), "kit-%ld-%lld", tree->id, serial);
            *out = label(name);
            break;
        }
        case UIA_NamePropertyId: *out = label(item->name); break;
        case UIA_OrientationPropertyId:
            if (supports(*item, RangeId)) *out = integer(item->orientation);
            break;
        case UIA_HelpTextPropertyId: *out = label(item->hint); break;
        case UIA_IsEnabledPropertyId: *out = boolean(item->enabled && IsWindowEnabled(tree->hwnd)); break;
        case UIA_IsKeyboardFocusablePropertyId: *out = boolean(item->enabled && can(*item, MARKI_ACT_FOCUS)); break;
        case UIA_IsPasswordPropertyId: *out = boolean(item->password); break;
        case UIA_IsOffscreenPropertyId:
            *out = boolean(!IsWindowVisible(tree->hwnd) || !current.bounds(tree->hwnd, *item).width);
            break;
        case UIA_IsContentElementPropertyId: case UIA_IsControlElementPropertyId: *out = boolean(true); break;
        case UIA_IsInvokePatternAvailablePropertyId: *out = boolean(supports(*item, InvokeId)); break;
        case UIA_IsSelectionPatternAvailablePropertyId: *out = boolean(supports(*item, SelectionId)); break;
        case UIA_IsSelectionItemPatternAvailablePropertyId: *out = boolean(supports(*item, SelectionItemId)); break;
        case UIA_IsTogglePatternAvailablePropertyId: *out = boolean(supports(*item, ToggleId)); break;
        case UIA_IsValuePatternAvailablePropertyId: *out = boolean(supports(*item, ValueId)); break;
        case UIA_IsRangeValuePatternAvailablePropertyId: *out = boolean(supports(*item, RangeId)); break;
        case UIA_IsScrollItemPatternAvailablePropertyId: *out = boolean(supports(*item, ScrollItemId)); break;
        case UIA_ValueValuePropertyId:
            if (item->password) return E_ACCESSDENIED;
            *out = label(item->value);
            break;
        case UIA_ValueIsReadOnlyPropertyId: if (supports(*item, ValueId)) *out = boolean(immutable(*item)); break;
        case UIA_RangeValueValuePropertyId: if (supports(*item, RangeId)) *out = number(item->current); break;
        case UIA_RangeValueIsReadOnlyPropertyId: if (supports(*item, RangeId)) *out = boolean(immutable(*item)); break;
        case UIA_RangeValueMinimumPropertyId: if (supports(*item, RangeId)) *out = number(item->minimum); break;
        case UIA_RangeValueMaximumPropertyId: if (supports(*item, RangeId)) *out = number(item->maximum); break;
        case UIA_RangeValueSmallChangePropertyId: case UIA_RangeValueLargeChangePropertyId:
            if (supports(*item, RangeId)) *out = number(item->step);
            break;
        case UIA_ToggleToggleStatePropertyId:
            if (supports(*item, ToggleId)) *out = integer(item->selected ? ToggleState_On : ToggleState_Off);
            break;
        case UIA_SelectionItemIsSelectedPropertyId:
            if (supports(*item, SelectionItemId) || item->selected) *out = boolean(item->selected);
            break;
        case 30135: if (item->role == MARKI_ROLE_STATUS) *out = integer(1); break; // LiveSetting_Polite
        case 30152: if (item->index >= 0) *out = integer(item->index + 1); break; // PositionInSet
        case 30153: if (item->count > 0) *out = integer(item->count); break; // SizeOfSet
    }
    return out->vt == VT_BSTR && !out->bstrVal ? E_OUTOFMEMORY : S_OK;
}

HRESULT Element::get_HostRawElementProvider(Simple **out) {
    if (!out) return E_POINTER;
    *out = nullptr;
    Read current(tree);
    if (!current.node(this)) return unavailable;
    return serial ? S_OK : api.host(tree->hwnd, out);
}

HRESULT Element::Navigate(NavigateDirection direction, Fragment **out) {
    if (!out) return E_POINTER;
    *out = nullptr;
    Read current(tree);
    auto item = current.node(this);
    if (!item) return unavailable;
    auto &frame = *current.frame;
    if (direction == NavigateDirection_Parent) {
        const Node *parent = serial ? frame.find(item->parent) : nullptr;
        return give(out, parent ? parent->provider : nullptr);
    }
    const bool child = direction == NavigateDirection_FirstChild || direction == NavigateDirection_LastChild;
    if (!child && !serial) return S_OK;
    const int step = direction == NavigateDirection_FirstChild || direction == NavigateDirection_NextSibling ? 1 : -1;
    int i = child ? (step == 1 ? 1 : frame.count - 1) : (int)(item - frame.nodes) + step;
    for (; i > 0 && i < frame.count; i += step)
        if (frame.nodes[i].parent == (child ? serial : item->parent)) return give(out, frame.nodes[i].provider);
    return S_OK;
}

HRESULT Element::GetRuntimeId(SAFEARRAY **out) {
    if (!out) return E_POINTER;
    *out = nullptr;
    if (!Read(tree).node(this)) return unavailable;
    if (!serial) return S_OK; // The host provides the HWND runtime id.
    auto array = SafeArrayCreateVector(VT_I4, 0, 4);
    if (!array) return E_OUTOFMEMORY;
    int parts[] = {UiaAppendRuntimeId, (int)tree->id, (int)serial, (int)(serial >> 32)};
    memcpy(array->pvData, parts, sizeof(parts));
    *out = array;
    return S_OK;
}

HRESULT Element::get_BoundingRectangle(UiaRect *out) {
    if (!out) return E_POINTER;
    Read current(tree);
    auto item = current.node(this);
    *out = item ? current.bounds(tree->hwnd, *item) : UiaRect{};
    return item ? S_OK : unavailable;
}
HRESULT Element::GetEmbeddedFragmentRoots(SAFEARRAY **out) {
    if (!out) return E_POINTER;
    *out = nullptr;
    return Read(tree).node(this) ? S_OK : unavailable;
}
HRESULT Element::get_FragmentRoot(Root **out) {
    if (!out) return E_POINTER;
    *out = nullptr;
    Read current(tree);
    if (!current.node(this)) return unavailable;
    return give(out, current.frame->nodes[0].provider);
}
HRESULT Element::ElementProviderFromPoint(double x, double y, Fragment **out) {
    if (!out) return E_POINTER;
    *out = nullptr;
    Read current(tree);
    if (!current.frame) return unavailable;
    for (int i = current.frame->count - 1; i >= 0; --i) {
        auto &item = current.frame->nodes[i];
        auto box = current.bounds(tree->hwnd, item);
        if (x >= box.left && y >= box.top && x < box.left + box.width && y < box.top + box.height)
            return give(out, item.provider);
    }
    return S_OK;
}
HRESULT Element::GetFocus(Fragment **out) {
    if (!out) return E_POINTER;
    *out = nullptr;
    Read current(tree);
    if (!current.frame) return unavailable;
    // Focus on an EDIT or another HWND belongs to its system provider.
    if (!tree->focused()) return S_OK;
    return give(out, current.frame->find(current.frame->focus)->provider);
}

HRESULT Element::Invoke() {
    Read current(tree);
    auto item = current.node(this);
    if (!item) return unavailable;
    return tree->post(this, can(*item, MARKI_ACT_PRESS) ? MARKI_ACT_PRESS : MARKI_ACT_DISMISS, nullptr);
}

HRESULT Element::GetSelection(SAFEARRAY **out) {
    if (!out) return E_POINTER;
    *out = nullptr;
    Read current(tree);
    if (!current.node(this)) return unavailable;
    Simple *selected = nullptr;
    for (int i = 1; i < current.frame->count; ++i) {
        auto &n = current.frame->nodes[i];
        if (n.parent == serial && n.role == MARKI_ROLE_ITEM && n.selected) {
            selected = n.provider;
            break;
        }
    }
    auto array = SafeArrayCreateVector(VT_UNKNOWN, 0, selected ? 1 : 0);
    if (!array) return E_OUTOFMEMORY;
    LONG index = 0;
    HRESULT result = selected ? SafeArrayPutElement(array, &index, selected) : S_OK;
    if (FAILED(result)) SafeArrayDestroy(array);
    else *out = array;
    return result;
}
HRESULT Element::get_CanSelectMultiple(BOOL *out) {
    if (!out) return E_POINTER;
    *out = FALSE;
    return Read(tree).node(this) ? S_OK : unavailable;
}
HRESULT Element::get_IsSelectionRequired(BOOL *out) { return get_CanSelectMultiple(out); }

HRESULT Element::Select() {
    Read current(tree);
    auto item = current.node(this);
    if (!item) return unavailable;
    if (!item->enabled) return disabled;
    return item->selected ? S_OK : tree->post(this, MARKI_ACT_PRESS, nullptr);
}
HRESULT Element::AddToSelection() {
    Read current(tree);
    auto item = current.node(this);
    if (!item) return unavailable;
    if (!item->selected) for (int i = 1; i < current.frame->count; ++i) {
        auto &n = current.frame->nodes[i];
        if (n.parent == item->parent && n.role == MARKI_ROLE_ITEM && n.selected) return invalid;
    }
    return Select();
}
HRESULT Element::RemoveFromSelection() {
    Read current(tree);
    auto item = current.node(this);
    if (!item) return unavailable;
    return item->selected ? invalid : S_OK;
}
HRESULT Element::get_SelectionContainer(Simple **out) {
    if (!out) return E_POINTER;
    *out = nullptr;
    Read current(tree);
    auto item = current.node(this);
    if (!item) return unavailable;
    auto parent = current.frame->find(item->parent);
    return give(out, parent && parent->role == MARKI_ROLE_LIST ? parent->provider : nullptr);
}

HRESULT Element::SetValue(LPCWSTR text) {
    if (!text) return E_INVALIDARG;
    char *bytes = utf8(text);
    if (!bytes) return E_OUTOFMEMORY;
    HRESULT result = tree->post(this, MARKI_ACT_SET_TEXT, bytes);
    SecureZeroMemory(bytes, strlen(bytes));
    free(bytes);
    return result;
}
HRESULT Element::SetValue(double value) {
    Read current(tree);
    auto item = current.node(this);
    if (!item) return unavailable;
    if (item->role == MARKI_ROLE_PROGRESS) return E_ACCESSDENIED;
    if (!isfinite(value) || value < item->minimum || value > item->maximum) return E_INVALIDARG;
    char text[64];
    snprintf(text, sizeof(text), "%.17g", value);
    if (char *comma = strchr(text, ',')) *comma = '.';
    return tree->post(this, MARKI_ACT_SET_VALUE, text);
}
HRESULT Element::get_Value(BSTR *out) {
    if (!out) return E_POINTER;
    *out = nullptr;
    Read current(tree);
    auto item = current.node(this);
    if (!item) return unavailable;
    if (item->password) return E_ACCESSDENIED;
    *out = SysAllocString(Wide(item->value ? item->value : "").text);
    return *out ? S_OK : E_OUTOFMEMORY;
}

template<class T, class F>
static HRESULT readProperty(Element *source, T *out, F extract, int pattern = 0) {
    if (!out) return E_POINTER;
    Read current(source->tree);
    auto item = current.node(source);
    // A client can hold a range provider while progress becomes indeterminate.
    if (item && pattern && !supports(*item, pattern)) return unavailable;
    *out = item ? extract(*item) : T{};
    return item ? S_OK : unavailable;
}
HRESULT Element::get_IsReadOnly(BOOL *out) { return readProperty(this, out, immutable); }
HRESULT Element::get_IsSelected(BOOL *out) { return readProperty(this, out, [](const Node &n) { return n.selected; }); }
HRESULT Element::get_ToggleState(ToggleState *out) {
    return readProperty(this, out, [](const Node &n) { return n.selected ? ToggleState_On : ToggleState_Off; });
}
HRESULT Element::get_Value(double *out) { return readProperty(this, out, [](const Node &n) { return n.current; }, RangeId); }
HRESULT Element::get_Maximum(double *out) { return readProperty(this, out, [](const Node &n) { return n.maximum; }, RangeId); }
HRESULT Element::get_Minimum(double *out) { return readProperty(this, out, [](const Node &n) { return n.minimum; }, RangeId); }
HRESULT Element::get_SmallChange(double *out) { return readProperty(this, out, [](const Node &n) { return n.step; }, RangeId); }
HRESULT Element::get_LargeChange(double *out) { return get_SmallChange(out); }

static bool changed(const char *a, const char *b) {
    return a != b && (!a || !b || strcmp(a, b) != 0);
}

void Frame::notify(const Frame &old) const {
    auto root = nodes[0].provider;
    const bool listen = api.subscribed();
    bool structure = count != old.count;
    bool moved = false;
    for (int i = 1; i < old.count; ++i) {
        auto &before = old.nodes[i];
        const Node *next = i < count && nodes[i].provider == before.provider ? &nodes[i] : nullptr;
        if (!next) {
            structure = true;
            next = find(before.serial);
            if (!next) forget(before.provider);
        }
        if (!next || !listen) continue;
        auto notify = [&](int property, VARIANT from, VARIANT to) {
            if (api.property) api.property(next->provider, property, from, to);
            VariantClear(&from);
            VariantClear(&to);
        };
        if (changed(before.name, next->name))
            notify(UIA_NamePropertyId, label(before.name), label(next->name));
        if (before.enabled != next->enabled)
            notify(UIA_IsEnabledPropertyId, boolean(before.enabled), boolean(next->enabled));
        if (before.offscreen != next->offscreen)
            notify(UIA_IsOffscreenPropertyId, boolean(before.offscreen), boolean(next->offscreen));
        if (!before.password && !next->password && changed(before.value, next->value))
            notify(UIA_ValueValuePropertyId, label(before.value), label(next->value));
        if (supports(before, RangeId) != supports(*next, RangeId))
            notify(UIA_IsRangeValuePatternAvailablePropertyId, boolean(supports(before, RangeId)),
                   boolean(supports(*next, RangeId)));
        else if (supports(*next, RangeId) && before.current != next->current)
            notify(UIA_RangeValueValuePropertyId, number(before.current), number(next->current));
        if (before.selected != next->selected) {
            if (next->role == MARKI_ROLE_CHECK_BOX)
                notify(UIA_ToggleToggleStatePropertyId, integer(before.selected), integer(next->selected));
            else {
                notify(UIA_SelectionItemIsSelectedPropertyId, boolean(before.selected), boolean(next->selected));
                if (api.event && next->role == MARKI_ROLE_ITEM && next->selected)
                    api.event(next->provider, 20012 /* SelectionItem_ElementSelected */);
            }
        }
        if (api.event && next->role == MARKI_ROLE_STATUS && changed(before.name, next->name))
            api.event(next->provider, 20024 /* LiveRegionChanged */);
        moved |= before.x != next->x || before.y != next->y || before.w != next->w || before.h != next->h;
    }
    if (!listen) return;
    if (structure && api.structure) api.structure(root, 2 /* ChildrenInvalidated */, nullptr, 0);
    else if (moved && api.event) api.event(root, 20008 /* LayoutInvalidated */);
    if (api.event && focus != old.focus && root->tree->focused())
        api.event(find(focus)->provider, 20005 /* AutomationFocusChanged */);
}

} // namespace WinUia

int marki_win_access_request(long long l) {
    // WM_GETOBJECT also carries e.g. OBJID_QUERYCLASSNAMEIDX, sent without a UIA client.
    return (LONG)l == UiaRootObjectId || (LONG)l == (LONG)OBJID_CLIENT;
}
void *marki_win_access(void *parent, void *owner, KitAccessAction callback) {
    if (!owner || !callback || !parent || !WinUia::api.load()) return nullptr;
    auto tree = new WinUia::Tree((HWND)parent, owner, callback);
    if (tree->bind()) return tree;
    marki_win_access_close(tree);
    return nullptr;
}
void marki_win_access_place(void *binding, double x, double y, double width, double height, double scale) {
    if (binding) ((WinUia::Tree *)binding)->place({x, y, width, height, scale});
}
void marki_win_access_update(void *binding, const KitAccessNode *nodes, int count, long long focus) {
    if (binding) ((WinUia::Tree *)binding)->update(nodes, count, focus);
}
void *marki_win_access_provider(void *binding) {
    if (!binding) return nullptr;
    auto tree = (WinUia::Tree *)binding;
    tree->retain();
    auto provider = tree->provider();
    tree->drop();
    return provider;
}
long long marki_win_access_object(void *binding, unsigned long long w, long long l) {
    if (!binding) return 0;
    HWND hwnd = ((WinUia::Tree *)binding)->hwnd;
    auto provider = (WinUia::Simple *)marki_win_access_provider(binding);
    if (!provider) return 0;
    LRESULT result = WinUia::api.publish(hwnd, w, l, provider);
    provider->Release();
    return result;
}
void marki_win_access_close(void *binding) {
    if (!binding) return;
    auto tree = (WinUia::Tree *)binding;
    tree->disconnect();
    tree->drop();
}

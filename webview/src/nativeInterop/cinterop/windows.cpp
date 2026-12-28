#define _WIN32_WINNT 0x0A00
#define NOMINMAX
#define UNICODE
#include <windows.h>
#include <rpcndr.h>
#include <shlobj.h>
#include <math.h>
#include <stdint.h>
#include <stdio.h>
#include "web.h"

// Retain the official SDK interface UUIDs with the Kotlin/Native MinGW toolchain.
#undef MIDL_INTERFACE
#define MIDL_INTERFACE(id) struct __declspec(uuid(id))
#include <WebView2.h>
#undef __uuidof

namespace {
template<class T> struct Com {
    T *ptr = nullptr;
    Com() = default;
    Com(const Com &) = delete;
    Com &operator=(const Com &) = delete;
    ~Com() { clear(); }
    void clear() { if (ptr) { T *old = ptr; ptr = nullptr; old->Release(); } }
    T *operator->() const { return ptr; }
    bool query(IUnknown *source) {
        return source && SUCCEEDED(source->QueryInterface(__uuidof(T), reinterpret_cast<void **>(&ptr))) && ptr;
    }
};

struct Text {
    LPWSTR ptr = nullptr;
    Text() = default;
    Text(const Text &) = delete;
    ~Text() { CoTaskMemFree(ptr); }
    bool read(const char *source) {
        int length = MultiByteToWideChar(CP_UTF8, MB_ERR_INVALID_CHARS, source, -1, nullptr, 0);
        if (!length) return false;
        ptr = static_cast<LPWSTR>(CoTaskMemAlloc(length * sizeof(WCHAR)));
        return ptr && MultiByteToWideChar(CP_UTF8, MB_ERR_INVALID_CHARS, source, -1, ptr, length) == length;
    }
};

// Only use an app-local loader and the shared release runtime. No search through the working directory.
static HMODULE loader() {
    static HMODULE module;
    if (module) return module;
    WCHAR path[32768];
    DWORD count = GetModuleFileNameW(nullptr, path, ARRAYSIZE(path));
    if (!count || count >= ARRAYSIZE(path)) return nullptr;
    WCHAR *name = wcsrchr(path, L'\\');
    if (!name || name - path + 22 >= static_cast<int>(ARRAYSIZE(path))) return nullptr;
    wcscpy(name + 1, L"WebView2Loader.dll");
    module = LoadLibraryExW(path, nullptr, LOAD_LIBRARY_SEARCH_DLL_LOAD_DIR | LOAD_LIBRARY_SEARCH_SYSTEM32);
    return module;
}

static bool releaseVersion(LPCWSTR version) {
    return version && *version && !version[wcsspn(version, L"0123456789.")];
}

template<class T> T exported(HMODULE module, const char *name) {
    return reinterpret_cast<T>(reinterpret_cast<void *>(GetProcAddress(module, name)));
}

// Register before the first navigation. Close removes every successful subscription, including
// a partial set if a later hook failed. The controller never owns a pointer to Kotlin storage.
#define HOOKS(X) \
    X(browser, NavigationStarting, NavigationStarting, navigation) \
    X(browser, FrameNavigationStarting, NavigationStarting, noFrame) \
    X(browser, NavigationCompleted, NavigationCompleted, completed) \
    X(browser, WebResourceRequested, WebResourceRequested, resource) \
    X(browser, PermissionRequested, PermissionRequested, permission) \
    X(browser, NewWindowRequested, NewWindowRequested, noWindow) \
    X(browser, DownloadStarting, DownloadStarting, noDownload) \
    X(browser, BasicAuthenticationRequested, BasicAuthenticationRequested, noAuthentication) \
    X(browser, ClientCertificateRequested, ClientCertificateRequested, noClientCertificate) \
    X(browser, ServerCertificateErrorDetected, ServerCertificateErrorDetected, noCertificateException) \
    X(browser, LaunchingExternalUriScheme, LaunchingExternalUriScheme, noExternal) \
    X(browser, DocumentTitleChanged, DocumentTitleChanged, title) \
    X(browser, WebMessageReceived, WebMessageReceived, message) \
    X(browser, ProcessFailed, ProcessFailed, processFailed) \
    X(controller, GotFocus, FocusChanged, gotFocus)

struct Session;
template<class Interface, class Method = decltype(&Interface::Invoke)> struct Handler;

// The asynchronous environment/controller completions may outlive the host or arrive after a
// window transfer. A retained session then has no owner, window or live browser.
template<class Interface, class A, class B>
struct Handler<Interface, HRESULT (STDMETHODCALLTYPE Interface::*)(A, B)> final : Interface {
    using Method = HRESULT (Session::*)(A, B);
    volatile LONG refs = 1;
    Session *session;
    Method method;
    Handler(Session *session, Method method);
    ~Handler();
    HRESULT STDMETHODCALLTYPE QueryInterface(REFIID iid, void **out) override {
        if (!out) return E_POINTER;
        *out = nullptr;
        if (iid != IID_IUnknown && iid != __uuidof(Interface)) return E_NOINTERFACE;
        *out = static_cast<Interface *>(this);
        AddRef();
        return S_OK;
    }
    ULONG STDMETHODCALLTYPE AddRef() override { return InterlockedIncrement(&refs); }
    ULONG STDMETHODCALLTYPE Release() override {
        ULONG left = InterlockedDecrement(&refs);
        if (!left) delete this;
        return left;
    }
    HRESULT STDMETHODCALLTYPE Invoke(A first, B second) override {
        return (session->*method)(first, second);
    }
};

struct Hook {
    EventRegistrationToken token = {};
    bool added = false;
};

struct Session {
    volatile LONG refs = 1;
    HWND parent;
    void *owner;
    mw_event callback;
    Text address, script;
    char *document = nullptr;
    bool visible = false, ready = false, failed = false, started = false, served = false;
    bool apartment = false;
    UINT64 navigationId = 0;
    RECT bounds = {0, 0, 1, 1};
    Com<ICoreWebView2Environment10> environment;
    Com<ICoreWebView2Controller4> controller;
    Com<ICoreWebView2_22> browser;
#define TOKEN(object, name, type, method) Hook name;
    HOOKS(TOKEN)
#undef TOKEN

    Session(HWND parent, void *owner, mw_event callback) : parent(parent), owner(owner), callback(callback) {}
    ~Session() {
        free(document);
        if (apartment) CoUninitialize();
    }
    void release() { if (InterlockedDecrement(&refs) == 0) delete this; }
    template<class I, class F> HRESULT bind(typename Handler<I>::Method method, F attach) {
        auto *handler = new Handler<I>(this, method);
        HRESULT result = attach(handler);
        handler->Release();
        return result;
    }
    void send(int kind, const char *text = nullptr) {
        if (!owner || failed) return;
        if (kind == MW_ERROR || kind == MW_UNAVAILABLE) failed = true;
        callback(owner, kind, text);
    }
    void sendText(int kind, LPCWSTR value, int maxLength) {
        if (!value || wcslen(value) > static_cast<size_t>(maxLength)) return;
        int n = WideCharToMultiByte(CP_UTF8, WC_ERR_INVALID_CHARS, value, -1, nullptr, 0, nullptr, nullptr);
        if (!n) return;
        auto *data = static_cast<char *>(malloc(n));
        if (data && WideCharToMultiByte(CP_UTF8, WC_ERR_INVALID_CHARS, value, -1, data, n, nullptr, nullptr) == n)
            send(kind, data);
        free(data);
    }
    HRESULT unavailable(const char *detail) { send(MW_UNAVAILABLE, detail); return S_OK; }
    HRESULT error(const char *detail) { send(MW_ERROR, detail); return S_OK; }
    bool matches(LPCWSTR url) const { return owner && !failed && url && !wcscmp(address.ptr, url); }
    bool current() const {
        Text source;
        return browser.ptr && SUCCEEDED(browser->get_Source(&source.ptr)) && matches(source.ptr);
    }

    void start() {
        HMODULE dll = loader();
        if (!dll) { unavailable("WebView2Loader.dll not found beside the application"); return; }
        auto version = exported<decltype(&GetAvailableCoreWebView2BrowserVersionString)>(
            dll, "GetAvailableCoreWebView2BrowserVersionString");
        auto create = exported<decltype(&CreateCoreWebView2EnvironmentWithOptions)>(
            dll, "CreateCoreWebView2EnvironmentWithOptions");
        Text found;
        if (!version || !create || FAILED(version(nullptr, &found.ptr)) || !releaseVersion(found.ptr)) {
            unavailable("Shared WebView2 Runtime unavailable");
            return;
        }
        apartment = SUCCEEDED(CoInitializeEx(nullptr, COINIT_APARTMENTTHREADED));
        if (!apartment) { unavailable("WebView2 needs a UI thread in an STA"); return; }
        WCHAR folder[MAX_PATH], executable[MAX_PATH];
        DWORD n = GetModuleFileNameW(nullptr, executable, ARRAYSIZE(executable));
        if (FAILED(SHGetFolderPathW(nullptr, CSIDL_LOCAL_APPDATA, nullptr, 0, folder)) ||
            !n || n >= ARRAYSIZE(executable)) { unavailable("WebView2 data directory unavailable"); return; }
        LPCWSTR name = wcsrchr(executable, L'\\');
        if (!name || wcslen(name) + wcslen(folder) + 20 >= MAX_PATH) {
            unavailable("WebView2 data directory unavailable"); return;
        }
        wcscat(folder, L"\\MarkI\\WebView2");
        wcscat(folder, name);
        if (FAILED(bind<ICoreWebView2CreateCoreWebView2EnvironmentCompletedHandler>(
            &Session::environmentReady, [&](auto *handler) { return create(nullptr, folder, nullptr, handler); })))
            unavailable("Cannot start WebView2");
    }

    HRESULT environmentReady(HRESULT result, ICoreWebView2Environment *value) {
        if (!owner) return S_OK;
        Text version;
        Com<ICoreWebView2ControllerOptions> options;
        if (FAILED(result) || !environment.query(value) ||
            FAILED(environment->get_BrowserVersionString(&version.ptr)) || !releaseVersion(version.ptr) ||
            FAILED(environment->CreateCoreWebView2ControllerOptions(&options.ptr)) || !options.ptr ||
            FAILED(options->put_IsInPrivateModeEnabled(TRUE))) return unavailable("WebView2 private controller unavailable");
        if (FAILED(bind<ICoreWebView2CreateCoreWebView2ControllerCompletedHandler>(
            &Session::controllerReady, [&](auto *handler) {
                return environment->CreateCoreWebView2ControllerWithOptions(parent, options.ptr, handler);
            }))) return unavailable("Cannot create WebView2 controller");
        return S_OK;
    }

    HRESULT controllerReady(HRESULT result, ICoreWebView2Controller *value) {
        if (!owner || failed || FAILED(result) || !controller.query(value)) {
            if (value) value->Close();
            return unavailable("WebView2 controller unavailable");
        }
        Com<ICoreWebView2> base;
        Com<ICoreWebView2Settings> initial;
        Com<ICoreWebView2Settings6> settings;
        if (FAILED(controller->put_IsVisible(FALSE)) || FAILED(controller->put_AllowExternalDrop(FALSE)) ||
            FAILED(controller->get_CoreWebView2(&base.ptr)) || !browser.query(base.ptr) ||
            FAILED(browser->get_Settings(&initial.ptr)) || !settings.query(initial.ptr) ||
            FAILED(settings->put_IsScriptEnabled(FALSE)) ||
            FAILED(settings->put_IsWebMessageEnabled(script.ptr != nullptr)) ||
            FAILED(settings->put_AreDefaultScriptDialogsEnabled(FALSE)) ||
            FAILED(settings->put_AreDevToolsEnabled(FALSE)) ||
            FAILED(settings->put_AreBrowserAcceleratorKeysEnabled(FALSE)) ||
            FAILED(settings->put_AreDefaultContextMenusEnabled(FALSE)) ||
            FAILED(settings->put_AreHostObjectsAllowed(FALSE)) ||
            FAILED(settings->put_IsPasswordAutosaveEnabled(FALSE)) ||
            FAILED(settings->put_IsGeneralAutofillEnabled(FALSE)) ||
            FAILED(settings->put_IsSwipeNavigationEnabled(FALSE)) ||
            FAILED(settings->put_IsBuiltInErrorPageEnabled(FALSE)) ||
            FAILED(browser->AddWebResourceRequestedFilterWithRequestSourceKinds(L"*",
                COREWEBVIEW2_WEB_RESOURCE_CONTEXT_ALL, COREWEBVIEW2_WEB_RESOURCE_REQUEST_SOURCE_KINDS_ALL)))
            return unavailable("WebView2 policy interfaces unavailable");
#define SUBSCRIBE(object, name, type, method) \
        if (FAILED(bind<ICoreWebView2##type##EventHandler>(&Session::method, [&](auto *handler) { \
                return object->add_##name(handler, &name.token); \
            }))) return unavailable("Missing WebView2 event " #name); \
        name.added = true;
        HOOKS(SUBSCRIBE)
#undef SUBSCRIBE
        if (FAILED(controller->put_Bounds(bounds)) || FAILED(controller->put_IsVisible(visible)) ||
            FAILED(browser->Navigate(address.ptr))) return error("WebView2 navigation failed");
        return S_OK;
    }

    HRESULT navigation(ICoreWebView2 *, ICoreWebView2NavigationStartingEventArgs *args) {
        Text target;
        BOOL redirect = TRUE, user = FALSE;
        bool readable = SUCCEEDED(args->get_Uri(&target.ptr));
        if (!started && readable && matches(target.ptr) && SUCCEEDED(args->get_IsRedirected(&redirect)) &&
            !redirect && SUCCEEDED(args->get_NavigationId(&navigationId))) {
            started = true;
            return S_OK;
        }
        args->put_Cancel(TRUE);
        if (!ready) return error("Navigation or redirect denied");
        if (!document && readable && SUCCEEDED(args->get_IsUserInitiated(&user)) && user)
            sendText(MW_NAVIGATE, target.ptr, MW_MAX_URL);
        return S_OK;
    }

    HRESULT resource(ICoreWebView2 *, ICoreWebView2WebResourceRequestedEventArgs *args) {
        if (!environment.ptr) return E_ABORT;
        Com<ICoreWebView2WebResourceRequest> request;
        COREWEBVIEW2_WEB_RESOURCE_CONTEXT context = COREWEBVIEW2_WEB_RESOURCE_CONTEXT_ALL;
        Text url, method;
        bool main = !served && SUCCEEDED(args->get_Request(&request.ptr)) && request.ptr &&
            SUCCEEDED(args->get_ResourceContext(&context)) && context == COREWEBVIEW2_WEB_RESOURCE_CONTEXT_DOCUMENT &&
            SUCCEEDED(request->get_Method(&method.ptr)) && method.ptr && !wcscmp(method.ptr, L"GET") &&
            SUCCEEDED(request->get_Uri(&url.ptr)) && matches(url.ptr);
        if (main) {
            served = true;
            if (!document) return S_OK;
        }
        Com<IStream> body;
        Com<ICoreWebView2WebResourceResponse> response;
        if (main) {
            ULONG length = static_cast<ULONG>(strlen(document)), written = 0;
            LARGE_INTEGER zero = {};
            if (FAILED(CreateStreamOnHGlobal(nullptr, TRUE, &body.ptr)) || !body.ptr ||
                FAILED(body->Write(document, length, &written)) || written != length ||
                FAILED(body->Seek(zero, STREAM_SEEK_SET, nullptr))) main = false;
        }
        LPCWSTR headers = L"Content-Type: text/html; charset=utf-8\r\nCache-Control: no-store\r\n"
                          L"X-Content-Type-Options: nosniff\r\nReferrer-Policy: no-referrer\r\n"
                          L"Content-Security-Policy: default-src 'none'; script-src 'none'; style-src 'unsafe-inline'; "
                          L"frame-ancestors 'none'; base-uri 'none'; form-action 'none'\r\n";
        if (FAILED(environment->CreateWebResourceResponse(main ? body.ptr : nullptr, main ? 200 : 403,
                main ? L"OK" : L"Denied", headers, &response.ptr)) || !response.ptr ||
            FAILED(args->put_Response(response.ptr))) {
            if (browser.ptr) browser->Stop();
            return error("WebView2 resource filter failed");
        }
        return S_OK;
    }

    HRESULT completed(ICoreWebView2 *, ICoreWebView2NavigationCompletedEventArgs *args) {
        UINT64 id = 0;
        BOOL success = FALSE;
        int status = 0;
        Com<ICoreWebView2NavigationCompletedEventArgs2> info;
        if (!owner || failed || ready || FAILED(args->get_NavigationId(&id)) || id != navigationId) return S_OK;
        if (!started || !served || FAILED(args->get_IsSuccess(&success)) || !success || !current() ||
            !info.query(args) || FAILED(info->get_HttpStatusCode(&status)) || status < 200 || status >= 300)
            return error("WebView2 document load failed");
        title(browser.ptr, nullptr);
        if (script.ptr) {
            if (FAILED(bind<ICoreWebView2ExecuteScriptCompletedHandler>(&Session::scriptReady,
                [&](auto *handler) { return browser->ExecuteScript(script.ptr, handler); })))
                return error("WebView2 application script unavailable");
        } else {
            ready = true;
            send(MW_READY);
        }
        return S_OK;
    }

    HRESULT scriptReady(HRESULT status, LPCWSTR value) {
        if (!current() || FAILED(status) || !value || wcscmp(value, L"true"))
            return error("Local application script failed");
        ready = true;
        send(MW_READY);
        return S_OK;
    }

    HRESULT message(ICoreWebView2 *, ICoreWebView2WebMessageReceivedEventArgs *args) {
        if (!script.ptr || !current()) return S_OK;
        Text source, json;
        if (FAILED(args->get_Source(&source.ptr)) || !matches(source.ptr) ||
            FAILED(args->get_WebMessageAsJson(&json.ptr)) || !json.ptr) return S_OK;
        // The wire grammar needs no JSON escapes. Reject embedded NUL, non-strings and extra fields.
        size_t size = wcslen(json.ptr);
        if (size <= 2 || size > MW_MAX_WIRE + 2 || json.ptr[0] != '"' || json.ptr[size - 1] != '"') return S_OK;
        json.ptr[size - 1] = 0;
        if (!wcspbrk(json.ptr + 1, L"\\\"")) sendText(MW_MESSAGE, json.ptr + 1, MW_MAX_WIRE);
        return S_OK;
    }
    HRESULT title(ICoreWebView2 *view, IUnknown *) {
        Text name;
        if (owner && SUCCEEDED(view->get_DocumentTitle(&name.ptr))) sendText(MW_TITLE, name.ptr, 2048);
        return S_OK;
    }
    HRESULT gotFocus(ICoreWebView2Controller *, IUnknown *) { send(MW_FOCUS); return S_OK; }
    HRESULT processFailed(ICoreWebView2 *, ICoreWebView2ProcessFailedEventArgs *args) {
        COREWEBVIEW2_PROCESS_FAILED_KIND kind;
        if (FAILED(args->get_ProcessFailedKind(&kind))) return error("WebView2 process failed");
        COREWEBVIEW2_PROCESS_FAILED_REASON reason = COREWEBVIEW2_PROCESS_FAILED_REASON_UNEXPECTED;
        int code = 0;
        Com<ICoreWebView2ProcessFailedEventArgs2> details;
        if (details.query(args)) {
            details->get_Reason(&reason);
            details->get_ExitCode(&code);
        }
        char message[112];
        snprintf(message, sizeof(message), "WebView2 process failed (kind %d, reason %d, exit 0x%08x)",
                 (int)kind, (int)reason, (unsigned)code);
        // The runtime restarts GPU and utility processes. The document and its owner remain live.
        if (kind == COREWEBVIEW2_PROCESS_FAILED_KIND_GPU_PROCESS_EXITED ||
            kind == COREWEBVIEW2_PROCESS_FAILED_KIND_UTILITY_PROCESS_EXITED) {
            send(MW_NOTICE, message);
            return S_OK;
        }
        return error(message);
    }
    HRESULT noFrame(ICoreWebView2 *, ICoreWebView2NavigationStartingEventArgs *args) {
        return args->put_Cancel(TRUE);
    }
    HRESULT noWindow(ICoreWebView2 *, ICoreWebView2NewWindowRequestedEventArgs *args) {
        return args->put_Handled(TRUE);
    }
    HRESULT noDownload(ICoreWebView2 *, ICoreWebView2DownloadStartingEventArgs *args) {
        args->put_Handled(TRUE);
        return args->put_Cancel(TRUE);
    }
    HRESULT noAuthentication(ICoreWebView2 *, ICoreWebView2BasicAuthenticationRequestedEventArgs *args) {
        return args->put_Cancel(TRUE);
    }
    HRESULT noClientCertificate(ICoreWebView2 *, ICoreWebView2ClientCertificateRequestedEventArgs *args) {
        args->put_Handled(TRUE);
        return args->put_Cancel(TRUE);
    }
    HRESULT noCertificateException(ICoreWebView2 *, ICoreWebView2ServerCertificateErrorDetectedEventArgs *args) {
        return args->put_Action(COREWEBVIEW2_SERVER_CERTIFICATE_ERROR_ACTION_CANCEL);
    }
    HRESULT noExternal(ICoreWebView2 *, ICoreWebView2LaunchingExternalUriSchemeEventArgs *args) {
        return args->put_Cancel(TRUE);
    }
    HRESULT permission(ICoreWebView2 *, ICoreWebView2PermissionRequestedEventArgs *args) {
        return args->put_State(COREWEBVIEW2_PERMISSION_STATE_DENY);
    }
    void close() {
        owner = nullptr;
        callback = nullptr;
        parent = nullptr;
#define UNSUBSCRIBE(object, name, type, method) if (name.added) object->remove_##name(name.token);
        HOOKS(UNSUBSCRIBE)
#undef UNSUBSCRIBE
        if (browser.ptr) browser->Stop();
        if (controller.ptr) controller->Close();
        browser.clear();
        controller.clear();
        environment.clear();
        release();
    }
};

template<class I, class A, class B>
Handler<I, HRESULT (STDMETHODCALLTYPE I::*)(A, B)>::Handler(Session *s, Method action) : session(s), method(action) {
    InterlockedIncrement(&session->refs);
}
template<class I, class A, class B>
Handler<I, HRESULT (STDMETHODCALLTYPE I::*)(A, B)>::~Handler() { session->release(); }
} // namespace

// UI Automation can bind before the first paint. Reserve the apartment before creating a window.
// On an incompatible existing apartment, do not uninitialize the host. Creation will fail closed.
int mw_enter_loop(void) { return SUCCEEDED(CoInitializeEx(nullptr, COINIT_APARTMENTTHREADED)); }
void mw_leave_loop(void) { CoUninitialize(); }

void *mw_create(void *parent, void *owner, mw_event callback, const char *address,
                const char *document, const char *script) {
    if (script && !document) return nullptr;
    auto *s = new Session(static_cast<HWND>(parent), owner, callback);
    if (!s->address.read(address) || (script && !s->script.read(script)) ||
        (document && !(s->document = _strdup(document)))) {
        s->close();
        return nullptr;
    }
    s->start();
    return s;
}

void mw_place(void *handle, double width, double height, double density, const char *name) {
    auto *s = static_cast<Session *>(handle);
    s->bounds = {0, 0, static_cast<LONG>(ceil(width * density)), static_cast<LONG>(ceil(height * density))};
    Text label;
    if (label.read(name)) SetWindowTextW(s->parent, label.ptr);
    if (s->controller.ptr) {
        s->controller->put_Bounds(s->bounds);
        s->controller->NotifyParentWindowPositionChanged();
    }
}
void mw_show(void *handle, int visible) {
    auto *s = static_cast<Session *>(handle);
    s->visible = visible != 0;
    if (s->controller.ptr) s->controller->put_IsVisible(s->visible);
}
int mw_focus(void *handle) {
    auto *s = static_cast<Session *>(handle);
    return s->visible && s->ready && s->controller.ptr &&
        SUCCEEDED(s->controller->MoveFocus(COREWEBVIEW2_MOVE_FOCUS_REASON_PROGRAMMATIC));
}
int mw_post(void *handle, const char *invocation) {
    auto *s = static_cast<Session *>(handle);
    Text source;
    return s->ready && s->script.ptr && s->current() && source.read(invocation) &&
        SUCCEEDED(s->browser->ExecuteScript(source.ptr, nullptr));
}
void mw_close(void *handle) { static_cast<Session *>(handle)->close(); }

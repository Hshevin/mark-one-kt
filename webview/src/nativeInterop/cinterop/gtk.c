#include "web.h"
#include <gtk/gtk.h>
#include <glib/gstdio.h>
#include <dlfcn.h>
#include <math.h>
#include <string.h>

// Resolve the stable 4.1 ABI at first use. The core GTK toolchain needs no WebKit SDK.
// Never unload a library that may have registered process-wide GTypes.
#define WEBKIT_API(F) \
    F(void *, webkit_web_context_new_ephemeral, (void)) \
    F(void, webkit_web_context_set_sandbox_enabled, (void *, gboolean)) \
    F(gboolean, webkit_web_context_get_sandbox_enabled, (void *)) \
    F(GtkWidget *, webkit_web_view_new_with_context, (void *)) \
    F(gboolean, webkit_web_view_is_ephemeral, (void *)) \
    F(void *, webkit_web_view_get_settings, (void *)) \
    F(void, webkit_settings_set_enable_javascript, (void *, gboolean)) \
    F(void, webkit_settings_set_enable_javascript_markup, (void *, gboolean)) \
    F(void, webkit_settings_set_allow_file_access_from_file_urls, (void *, gboolean)) \
    F(void, webkit_settings_set_allow_universal_access_from_file_urls, (void *, gboolean)) \
    F(void, webkit_settings_set_allow_top_navigation_to_data_urls, (void *, gboolean)) \
    F(void, webkit_settings_set_enable_media, (void *, gboolean)) \
    F(void, webkit_settings_set_javascript_can_open_windows_automatically, (void *, gboolean)) \
    F(void, webkit_settings_set_javascript_can_access_clipboard, (void *, gboolean)) \
    F(void, webkit_settings_set_enable_developer_extras, (void *, gboolean)) \
    F(void *, webkit_web_view_get_user_content_manager, (void *)) \
    F(void *, webkit_user_content_filter_store_new, (const char *)) \
    F(void, webkit_user_content_filter_store_save, (void *, const char *, GBytes *, GCancellable *, GAsyncReadyCallback, gpointer)) \
    F(void *, webkit_user_content_filter_store_save_finish, (void *, GAsyncResult *, GError **)) \
    F(void, webkit_user_content_manager_add_filter, (void *, void *)) \
    F(void, webkit_user_content_filter_unref, (void *)) \
    F(gboolean, webkit_user_content_manager_register_script_message_handler_in_world, (void *, const char *, const char *)) \
    F(void, webkit_user_content_manager_unregister_script_message_handler_in_world, (void *, const char *, const char *)) \
    F(void, webkit_web_view_load_html, (void *, const char *, const char *)) \
    F(void, webkit_web_view_load_uri, (void *, const char *)) \
    F(const char *, webkit_web_view_get_uri, (void *)) \
    F(const char *, webkit_web_view_get_title, (void *)) \
    F(void, webkit_web_view_stop_loading, (void *)) \
    F(void, webkit_web_view_evaluate_javascript, (void *, const char *, gssize, const char *, const char *, GCancellable *, GAsyncReadyCallback, gpointer)) \
    F(void *, webkit_web_view_evaluate_javascript_finish, (void *, GAsyncResult *, GError **)) \
    F(void *, webkit_javascript_result_get_js_value, (void *)) \
    F(gboolean, jsc_value_is_string, (void *)) \
    F(GBytes *, jsc_value_to_string_as_bytes, (void *)) \
    F(gboolean, jsc_value_is_boolean, (void *)) \
    F(gboolean, jsc_value_to_boolean, (void *)) \
    F(void, webkit_policy_decision_ignore, (void *)) \
    F(void, webkit_policy_decision_use, (void *)) \
    F(void *, webkit_navigation_policy_decision_get_navigation_action, (void *)) \
    F(gboolean, webkit_navigation_action_is_redirect, (void *)) \
    F(gboolean, webkit_navigation_action_is_user_gesture, (void *)) \
    F(int, webkit_navigation_action_get_navigation_type, (void *)) \
    F(void *, webkit_navigation_action_get_request, (void *)) \
    F(const char *, webkit_uri_request_get_uri, (void *)) \
    F(gboolean, webkit_response_policy_decision_is_main_frame_main_resource, (void *)) \
    F(gboolean, webkit_response_policy_decision_is_mime_type_supported, (void *)) \
    F(void *, webkit_response_policy_decision_get_response, (void *)) \
    F(const char *, webkit_uri_response_get_uri, (void *)) \
    F(guint, webkit_uri_response_get_status_code, (void *)) \
    F(const char *, webkit_uri_response_get_mime_type, (void *)) \
    F(void *, webkit_uri_response_get_http_headers, (void *)) \
    F(const char *, soup_message_headers_get_one, (void *, const char *)) \
    F(void, webkit_download_cancel, (void *)) \
    F(void, webkit_permission_request_deny, (void *)) \
    F(void, webkit_file_chooser_request_cancel, (void *)) \
    F(void, webkit_authentication_request_cancel, (void *))

#define DECLARE(type, name, args) static type (*name) args;
WEBKIT_API(DECLARE)
#undef DECLARE

static gboolean load_webkit(void) {
    static void *module;
    static gboolean loaded;
    if (loaded) return TRUE;
    if (!module) module = dlopen("libwebkit2gtk-4.1.so.0", RTLD_LOCAL | RTLD_NOW);
    if (!module) return FALSE;
#define LOOKUP(type, name, args) if (!(name = dlsym(module, #name))) return FALSE;
    WEBKIT_API(LOOKUP)
#undef LOOKUP
    loaded = TRUE;
    return TRUE;
}

enum { NAVIGATION_ACTION = 0, NEW_WINDOW_ACTION = 1, RESPONSE = 2 };
enum { LOAD_REDIRECTED = 1, LOAD_FINISHED = 3, LINK_CLICKED = 0 };
static const char world[] = "MarkI.LocalDocument";

typedef struct {
    void *owner, *context, *manager;
    mw_event event;
    GtkWidget *view;
    char *address, *document, *script, *folder;
    int refs;
    gboolean started, ready, failed, registered;
} Session;

static Session *retain(Session *s) { s->refs++; return s; }
static void release(Session *s) {
    if (--s->refs) return;
    if (s->folder) {
        GDir *dir = g_dir_open(s->folder, 0, NULL);
        if (dir) {
            const char *name;
            while ((name = g_dir_read_name(dir))) {
                char *path = g_build_filename(s->folder, name, NULL);
                g_unlink(path);
                g_free(path);
            }
            g_dir_close(dir);
        }
        g_rmdir(s->folder);
    }
    g_free(s->folder);
    g_free(s->address);
    g_free(s->document);
    g_free(s->script);
    g_free(s);
}

static void emit(Session *s, int kind, const char *text) {
    if (!s->owner || s->failed) return;
    if (kind == MW_ERROR || kind == MW_UNAVAILABLE) s->failed = TRUE;
    s->event(s->owner, kind, text);
}

static gboolean matches(Session *s) {
    return s->owner && !s->failed && !g_strcmp0(s->address, webkit_web_view_get_uri(s->view));
}

static gboolean decide(GtkWidget *view, void *decision, int kind, Session *s) {
    (void)view;
    gboolean allow = FALSE;
    if (kind == NAVIGATION_ACTION) {
        void *action = webkit_navigation_policy_decision_get_navigation_action(decision);
        const char *url = webkit_uri_request_get_uri(webkit_navigation_action_get_request(action));
        allow = !s->started && !s->failed && !webkit_navigation_action_is_redirect(action) && !g_strcmp0(url, s->address);
        if (allow) s->started = TRUE;
        // A denied subframe can arrive before the allowed top document finishes.
        else if (!s->started || (!s->ready && webkit_navigation_action_is_redirect(action)))
            emit(s, MW_ERROR, "Navigation or redirect denied");
        else if (!s->document && webkit_navigation_action_is_user_gesture(action) &&
                 webkit_navigation_action_get_navigation_type(action) == LINK_CLICKED && url && strlen(url) <= MW_MAX_URL)
            emit(s, MW_NAVIGATE, url);
    } else if (kind == RESPONSE && webkit_response_policy_decision_is_main_frame_main_resource(decision)) {
        void *response = webkit_response_policy_decision_get_response(decision);
        const char *mime = webkit_uri_response_get_mime_type(response);
        guint code = webkit_uri_response_get_status_code(response);
        void *headers = webkit_uri_response_get_http_headers(response);
        const char *disposition = headers ? soup_message_headers_get_one(headers, "Content-Disposition") : NULL;
        allow = !s->failed && !g_strcmp0(s->address, webkit_uri_response_get_uri(response)) &&
            webkit_response_policy_decision_is_mime_type_supported(decision) &&
            (!g_strcmp0(mime, "text/html") || !g_strcmp0(mime, "text/plain")) &&
            (!disposition || !g_ascii_strncasecmp(disposition, "inline", 6)) &&
            (s->document || (code >= 200 && code < 300));
        if (!allow) emit(s, MW_ERROR, "Unexpected document response");
    }
    // New windows, frames and all unknown decision types are denied.
    if (allow) webkit_policy_decision_use(decision);
    else webkit_policy_decision_ignore(decision);
    return TRUE;
}

static void script_finished(GObject *view, GAsyncResult *result, gpointer data) {
    Session *s = data;
    void *value = webkit_web_view_evaluate_javascript_finish(view, result, NULL);
    if (matches(s) && value && jsc_value_is_boolean(value) && jsc_value_to_boolean(value)) {
        s->ready = TRUE;
        emit(s, MW_READY, NULL);
    } else emit(s, MW_ERROR, "Local application script failed");
    if (value) g_object_unref(value);
    release(s);
}

static void message(void *manager, void *result, Session *s) {
    if (s->manager != manager || !s->script || !matches(s)) return;
    void *value = webkit_javascript_result_get_js_value(result);
    if (!value || !jsc_value_is_string(value)) return;
    GBytes *bytes = jsc_value_to_string_as_bytes(value);
    if (!bytes) return;
    gsize length = 0;
    const char *text = g_bytes_get_data(bytes, &length);
    if (text && length <= MW_MAX_WIRE && g_utf8_validate(text, length, NULL)) {
        char *copy = g_strndup(text, length);
        emit(s, MW_MESSAGE, copy);
        g_free(copy);
    }
    g_bytes_unref(bytes);
}

static void title_changed(GtkWidget *view, GParamSpec *property, Session *s) {
    (void)property;
    const char *title = webkit_web_view_get_title(view);
    if (title && strlen(title) <= 8192) emit(s, MW_TITLE, title);
}

static void load_changed(GtkWidget *view, int phase, Session *s) {
    if (phase == LOAD_REDIRECTED) {
        emit(s, MW_ERROR, "Redirect denied");
        webkit_web_view_stop_loading(view);
        return;
    }
    if (phase != LOAD_FINISHED || s->failed) return;
    if (!matches(s) || s->ready || !s->started) {
        emit(s, MW_ERROR, "Document origin changed");
        return;
    }
    title_changed(view, NULL, s);
    if (s->script)
        webkit_web_view_evaluate_javascript(view, s->script, -1, world, NULL, NULL, script_finished, retain(s));
    else {
        s->ready = TRUE;
        emit(s, MW_READY, NULL);
    }
}

static gboolean load_failed(GtkWidget *view, int phase, const char *url, GError *error, Session *s) {
    (void)view; (void)phase; (void)url;
    if (!s->ready) {
        char *detail = g_strdup_printf("WebKitGTK load failed (%s %d)",
            error ? g_quark_to_string(error->domain) : "unknown", error ? error->code : 0);
        emit(s, MW_ERROR, detail);
        g_free(detail);
    }
    return TRUE;
}
static gboolean tls_failed(GtkWidget *view, const char *url, GTlsCertificate *certificate,
                           GTlsCertificateFlags flags, Session *s) {
    (void)view; (void)url; (void)certificate;
    char *detail = g_strdup_printf("WebKitGTK TLS certificate rejected (%u)", (unsigned)flags);
    emit(s, MW_ERROR, detail);
    g_free(detail);
    return TRUE;
}
static void terminated(GtkWidget *view, int reason, Session *s) {
    (void)view; (void)reason;
    emit(s, MW_ERROR, "WebKitGTK process terminated");
}
static gboolean focused(GtkWidget *view, GdkEvent *event, Session *s) {
    (void)view; (void)event;
    emit(s, MW_FOCUS, NULL);
    return FALSE;
}

static gboolean deny_permission(GtkWidget *view, void *request, Session *s) {
    (void)view; (void)s;
    webkit_permission_request_deny(request);
    return TRUE;
}
static gboolean deny_file(GtkWidget *view, void *request, Session *s) {
    (void)view; (void)s;
    webkit_file_chooser_request_cancel(request);
    return TRUE;
}
static gboolean deny_auth(GtkWidget *view, void *request, Session *s) {
    (void)view; (void)s;
    webkit_authentication_request_cancel(request);
    return TRUE;
}
static void deny_download(void *context, void *download, Session *s) {
    (void)context; (void)s;
    webkit_download_cancel(download);
}
static GtkWidget *deny_window(GtkWidget *view, void *action, Session *s) {
    (void)view; (void)action; (void)s;
    return NULL;
}
static gboolean deny_menu(GtkWidget *view, void *menu, GdkEvent *event, void *hit, Session *s) {
    (void)view; (void)menu; (void)event; (void)hit; (void)s;
    return TRUE;
}
static gboolean deny_dialog(GtkWidget *view, void *dialog, Session *s) {
    (void)view; (void)dialog; (void)s;
    return TRUE;
}

static void filter_ready(GObject *store, GAsyncResult *result, gpointer data) {
    Session *s = data;
    void *filter = webkit_user_content_filter_store_save_finish(store, result, NULL);
    if (!filter) emit(s, MW_UNAVAILABLE, "WebKitGTK content filters unavailable");
    else {
        if (s->owner) {
            webkit_user_content_manager_add_filter(s->manager, filter);
            if (s->document) webkit_web_view_load_html(s->view, s->document, s->address);
            else webkit_web_view_load_uri(s->view, s->address);
        }
        webkit_user_content_filter_unref(filter);
    }
    release(s);
}

void *mw_create(void *parent, void *owner, mw_event callback, const char *address,
                const char *document, const char *script) {
    if ((script && !document) || !load_webkit()) return NULL;
    void *context = webkit_web_context_new_ephemeral();
    if (!context) return NULL;
    webkit_web_context_set_sandbox_enabled(context, TRUE);
    if (!webkit_web_context_get_sandbox_enabled(context)) { g_object_unref(context); return NULL; }
    Session *s = g_new0(Session, 1);
    s->refs = 1;
    s->context = context;
    s->owner = owner;
    s->event = callback;
    s->address = g_strdup(address);
    s->document = g_strdup(document);
    s->script = g_strdup(script);
    s->view = g_object_ref_sink(webkit_web_view_new_with_context(context));
    s->manager = g_object_ref(webkit_web_view_get_user_content_manager(s->view));
    s->folder = g_dir_make_tmp("marki-web-XXXXXX", NULL);
    if (!s->folder || !webkit_web_view_is_ephemeral(s->view)) { mw_close(s); return NULL; }

    void *settings = webkit_web_view_get_settings(s->view);
    webkit_settings_set_enable_javascript(settings, script != NULL);
    webkit_settings_set_enable_javascript_markup(settings, FALSE);
    webkit_settings_set_allow_file_access_from_file_urls(settings, FALSE);
    webkit_settings_set_allow_universal_access_from_file_urls(settings, FALSE);
    webkit_settings_set_allow_top_navigation_to_data_urls(settings, FALSE);
    webkit_settings_set_enable_media(settings, FALSE);
    webkit_settings_set_javascript_can_open_windows_automatically(settings, FALSE);
    webkit_settings_set_javascript_can_access_clipboard(settings, FALSE);
    webkit_settings_set_enable_developer_extras(settings, FALSE);

    g_signal_connect(context, "download-started", G_CALLBACK(deny_download), s);
    g_signal_connect(s->view, "permission-request", G_CALLBACK(deny_permission), s);
    g_signal_connect(s->view, "run-file-chooser", G_CALLBACK(deny_file), s);
    g_signal_connect(s->view, "authenticate", G_CALLBACK(deny_auth), s);
    g_signal_connect(s->view, "create", G_CALLBACK(deny_window), s);
    g_signal_connect(s->view, "context-menu", G_CALLBACK(deny_menu), s);
    g_signal_connect(s->view, "script-dialog", G_CALLBACK(deny_dialog), s);
    g_signal_connect(s->view, "decide-policy", G_CALLBACK(decide), s);
    g_signal_connect(s->view, "notify::title", G_CALLBACK(title_changed), s);
    g_signal_connect(s->view, "load-changed", G_CALLBACK(load_changed), s);
    g_signal_connect(s->view, "load-failed", G_CALLBACK(load_failed), s);
    g_signal_connect(s->view, "load-failed-with-tls-errors", G_CALLBACK(tls_failed), s);
    g_signal_connect(s->view, "web-process-terminated", G_CALLBACK(terminated), s);
    g_signal_connect(s->view, "focus-in-event", G_CALLBACK(focused), s);
    if (script) {
        g_signal_connect(s->manager, "script-message-received::marki", G_CALLBACK(message), s);
        s->registered = webkit_user_content_manager_register_script_message_handler_in_world(s->manager, "marki", world);
        if (!s->registered) { mw_close(s); return NULL; }
    }
    gtk_widget_set_no_show_all(s->view, TRUE);
    gtk_fixed_put(GTK_FIXED(parent), s->view, 0, 0);
    const char *rules = document ?
        "[{\"trigger\":{\"url-filter\":\".*\"},\"action\":{\"type\":\"block\"}}]" :
        "[{\"trigger\":{\"url-filter\":\".*\"},\"action\":{\"type\":\"block\"}},"
         "{\"trigger\":{\"url-filter\":\"^https://\",\"resource-type\":[\"document\"]},"
          "\"action\":{\"type\":\"ignore-previous-rules\"}}]";
    GBytes *bytes = g_bytes_new_static(rules, strlen(rules));
    void *store = webkit_user_content_filter_store_new(s->folder);
    webkit_user_content_filter_store_save(store, "document", bytes, NULL, filter_ready, retain(s));
    g_object_unref(store);
    g_bytes_unref(bytes);
    return s;
}

void mw_place(void *handle, double width, double height, double density, const char *name) {
    (void)density;
    Session *s = handle;
    gtk_widget_set_size_request(s->view, (int)ceil(width), (int)ceil(height));
    atk_object_set_name(gtk_widget_get_accessible(s->view), name);
}

void mw_show(void *handle, int visible) {
    gtk_widget_set_visible(((Session *)handle)->view, visible != 0);
}

int mw_focus(void *handle) {
    Session *s = handle;
    if (!gtk_widget_get_mapped(s->view)) return 0;
    gtk_widget_grab_focus(s->view);
    return gtk_widget_is_focus(s->view);
}

int mw_post(void *handle, const char *invocation) {
    Session *s = handle;
    if (!s->ready || !s->script || !matches(s)) return 0;
    webkit_web_view_evaluate_javascript(s->view, invocation, -1, world, NULL, NULL, NULL, NULL);
    return 1;
}

void mw_close(void *handle) {
    Session *s = handle;
    s->owner = NULL;
    s->event = NULL;
    g_signal_handlers_disconnect_by_data(s->view, s);
    g_signal_handlers_disconnect_by_data(s->manager, s);
    g_signal_handlers_disconnect_by_data(s->context, s);
    if (s->registered)
        webkit_user_content_manager_unregister_script_message_handler_in_world(s->manager, "marki", world);
    webkit_web_view_stop_loading(s->view);
    gtk_widget_hide(s->view);
    // The parent retires its entire subtree outside the GTK draw traversal.
    g_object_unref(s->view);
    g_object_unref(s->manager);
    g_object_unref(s->context);
    release(s);
}

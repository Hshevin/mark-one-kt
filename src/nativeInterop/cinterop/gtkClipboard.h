#pragma once
#include "drawing.h"

// Preference order within a group. The first four groups match ClipboardFormat.
enum { CLIP_TEXT, CLIP_HTML, CLIP_FILES, CLIP_IMAGE, CLIP_TYPES };
static const struct { guint kind; const char *name; gboolean writable; } clip_targets[] = {
    {CLIP_TEXT, "UTF8_STRING", TRUE},
    {CLIP_TEXT, "text/plain;charset=utf-8", TRUE},
    {CLIP_TEXT, "text/plain;charset=UTF-8", FALSE},
    {CLIP_TEXT, "text/plain", TRUE},
    {CLIP_HTML, "text/html", TRUE},
    {CLIP_HTML, "text/html;charset=utf-8", TRUE},
    {CLIP_FILES, "text/uri-list", TRUE},
    {CLIP_IMAGE, "image/png", TRUE},
    {CLIP_IMAGE, "image/jpeg", FALSE},
};

static GtkClipboard *clip_board(const char *selection) {
    if (!gtk_init_check(NULL, NULL)) return NULL;
    GdkDisplay *display = gdk_display_get_default();
    if (!display || gdk_display_is_closed(display)) return NULL;
    if (selection && strcmp(G_OBJECT_TYPE_NAME(display), "GdkX11Display")) return NULL;
    GdkAtom atom = selection ? gdk_atom_intern(selection, FALSE) : GDK_SELECTION_CLIPBOARD;
    return gtk_clipboard_get_for_display(display, atom);
}

// gtk_clipboard_wait_for_* runs a nested main loop. An offer belongs to exactly one
// synchronous request. A change of owner during either wait invalidates the entire request.
typedef struct {
    GtkClipboard *board;
    gulong watch;
    gboolean changed;
    GdkAtom types[CLIP_TYPES];
    GtkSelectionData *result;
} ClipOffer;

static void clip_changed(GtkClipboard *board, GdkEventOwnerChange *event, gpointer data) {
    (void)board; (void)event;
    ((ClipOffer *)data)->changed = TRUE;
}

void *marki_gtk_clip_offer(const char *selection, int *flags) {
    GtkClipboard *board = clip_board(selection);
    if (!board) return NULL;
    ClipOffer *offer = g_try_new0(ClipOffer, 1);
    if (!offer) return NULL;
    offer->board = g_object_ref(board);
    offer->watch = g_signal_connect(board, "owner-change", G_CALLBACK(clip_changed), offer);
    GdkAtom *atoms = NULL;
    gint count = 0;
    *flags = 0;
    if (gtk_clipboard_wait_for_targets(board, &atoms, &count)) {
        for (guint i = 0; i < G_N_ELEMENTS(clip_targets); ++i) {
            guint kind = clip_targets[i].kind;
            if (offer->types[kind]) continue;
            GdkAtom target = gdk_atom_intern_static_string(clip_targets[i].name);
            for (gint j = 0; j < count; ++j) if (atoms[j] == target) {
                *flags |= 1 << kind;
                offer->types[kind] = target;
                break;
            }
        }
    }
    g_free(atoms);
    if (offer->changed) *flags = -1;
    return offer;
}

const void *marki_gtk_clip_read(void *request, int kind, int *length) {
    ClipOffer *offer = request;
    *length = -1;
    if (!offer || kind < 0 || kind >= CLIP_TYPES || !offer->types[kind] || offer->result) return NULL;
    if (!offer->changed)
        offer->result = gtk_clipboard_wait_for_contents(offer->board, offer->types[kind]);
    if (offer->changed) {
        *length = -2;
        return NULL;
    }
    if (!offer->result || gtk_selection_data_get_format(offer->result) != 8) return NULL;
    *length = gtk_selection_data_get_length(offer->result);
    return gtk_selection_data_get_data(offer->result);
}

void marki_gtk_clip_release(void *request) {
    ClipOffer *offer = request;
    g_signal_handler_disconnect(offer->board, offer->watch);
    if (offer->result) gtk_selection_data_free(offer->result);
    g_object_unref(offer->board);
    g_free(offer);
}

// GTK may serve a request long after write() returns. This is entirely owned, native
// storage. No Kotlin object, source image, borrowed pointer or drawing context survives.
typedef struct {
    guchar *bytes[CLIP_TYPES];
    guint size[CLIP_TYPES];
    guint limit, capacity;
    gboolean over;
} ClipPayload;

static void clip_supply(GtkClipboard *board, GtkSelectionData *data, guint kind, gpointer owner) {
    (void)board;
    ClipPayload *payload = owner;
    if (kind < CLIP_TYPES && payload->bytes[kind])
        gtk_selection_data_set(data, gtk_selection_data_get_target(data), 8,
                               payload->bytes[kind], (gint)payload->size[kind]);
}

static void clip_dispose(GtkClipboard *board, gpointer owner) {
    (void)board;
    ClipPayload *payload = owner;
    for (int i = 0; i < CLIP_TYPES; ++i) g_free(payload->bytes[i]);
    g_free(payload);
}

static cairo_status_t clip_png(void *owner, const unsigned char *data, unsigned length) {
    ClipPayload *payload = owner;
    guint used = payload->size[CLIP_IMAGE];
    if (length > payload->limit - used) {
        payload->over = TRUE;
        return CAIRO_STATUS_WRITE_ERROR;
    }
    if (used + length > payload->capacity) {
        guint next = MIN(payload->limit, MAX(used + length, MAX(4096u, payload->capacity * 2)));
        gpointer buffer = g_try_realloc(payload->bytes[CLIP_IMAGE], next);
        if (!buffer) return CAIRO_STATUS_NO_MEMORY;
        payload->bytes[CLIP_IMAGE] = buffer;
        payload->capacity = next;
    }
    if (length) memcpy(payload->bytes[CLIP_IMAGE] + used, data, length);
    payload->size[CLIP_IMAGE] = used + length;
    return CAIRO_STATUS_SUCCESS;
}

int marki_gtk_clip_write(const char *selection, const char *text, const char *html, const char *files,
                         KitImage *image, int limit) {
    GtkClipboard *board = clip_board(selection);
    if (!board) return -1;
    ClipPayload *payload = g_try_new0(ClipPayload, 1);
    if (!payload) return 0;
    const char *strings[] = {text, html, files};
    for (guint i = 0; i < G_N_ELEMENTS(strings); ++i) if (strings[i]) {
        size_t length = strlen(strings[i]);
        if (length > G_MAXINT || !(payload->bytes[i] = g_try_malloc(length + 1))) {
            clip_dispose(NULL, payload);
            return 0;
        }
        payload->size[i] = (guint)length;
        memcpy(payload->bytes[i], strings[i], length + 1);
    }
    if (image) {
        payload->limit = (guint)limit;
        if (cairo_surface_write_to_png_stream(image->surface, clip_png, payload) != CAIRO_STATUS_SUCCESS) {
            int status = payload->over ? -2 : 0;
            clip_dispose(NULL, payload);
            return status;
        }
    }
    GtkTargetEntry entries[G_N_ELEMENTS(clip_targets)];
    guint count = 0;
    for (guint i = 0; i < G_N_ELEMENTS(clip_targets); ++i) {
        guint kind = clip_targets[i].kind;
        if (clip_targets[i].writable && payload->bytes[kind])
            entries[count++] = (GtkTargetEntry){(gchar *)clip_targets[i].name, 0, kind};
    }
    if (count && gtk_clipboard_set_with_data(board, entries, count, clip_supply, clip_dispose, payload))
        return 1;
    clip_dispose(NULL, payload);
    return 0;
}

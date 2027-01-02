// Direct ATK checks for references that deliberately outlive the drawing area or its host.
// Compile the GTK adapter here to avoid shipping test entry points in the Kotlin library.
#include "../nativeInterop/cinterop/gtk.c"

typedef struct {
    int requested, action, removed;
    int menus, handled, file_batches;
    long long serial;
    char *value;
} Probe;

static int perform(void *data, long long serial, int action, const char *value) {
    Probe *probe = data;
    if (action == MARKI_ACT_ENABLE) ++probe->requested;
    probe->serial = serial;
    probe->action = action;
    g_free(probe->value);
    probe->value = g_strdup(value);
    return 1;
}

static void removed(AtkObject *parent, guint index, gpointer child, gpointer data) {
    (void)parent; (void)index; (void)child;
    ++((Probe *)data)->removed;
}

static void draw(void *data, void *cr, double width, double height, double scale, int dark) {
    (void)data; (void)cr; (void)width; (void)height; (void)scale; (void)dark;
}

static void ignore_mouse(void *data, int kind, double x, double y, double dx, double dy, int flags) {
    (void)data; (void)kind; (void)x; (void)y; (void)dx; (void)dy; (void)flags;
}
static void ignore_text(void *data, int token, const char *text) { (void)data; (void)token; (void)text; }
static void ignore_blur(void *data) { (void)data; }

static int request_menu(void *data, double x, double y) {
    Probe *probe = data;
    g_assert_cmpfloat(x, ==, 42.5);
    g_assert_cmpfloat(y, ==, 19.25);
    ++probe->menus;
    return probe->handled;
}

static int open_files(void *data, const char *const *paths, int count, double x, double y) {
    Probe *probe = data;
    g_assert_cmpfloat(x, ==, 14.0);
    g_assert_cmpfloat(y, ==, 37.0);
    ++probe->file_batches;
    g_assert_cmpint(count, ==, 2);
    g_assert_cmpstr(paths[0], ==, "/tmp/文 档#1");
    g_assert_cmpstr(paths[1], ==, "/tmp/second");
    return probe->handled;
}

static void check_files(Kit *host, Probe *probe) {
    gchar *local[] = { "file:///tmp/%E6%96%87%20%E6%A1%A3%231", "https://example.org/no",
        "file://remote/share", "file://localhost/tmp/second", NULL };
    gchar *other[] = { "file:relative", "file://remote/share", "file:////share/no",
        "file:///tmp/bad%00name", "https://example.org/no", "plain text", NULL };
    g_assert_false(deliver_files(host, local, 14, 37));
    marki_files_bind(host, open_files);
    if (host->hosted) {
        g_assert_null(host->files);
        return;
    }
    GtkTargetList *targets = gtk_drag_dest_get_target_list(host->window);
    g_assert_nonnull(targets);
    g_assert_true(gtk_target_list_find(targets, gdk_atom_intern_static_string("text/uri-list"), NULL));
    g_assert_false(gtk_target_list_find(targets, gdk_atom_intern_static_string("text/plain"), NULL));
    g_assert_false(deliver_files(host, other, 0, 0));
    g_assert_cmpint(probe->file_batches, ==, 0);
    probe->handled = 0;
    g_assert_false(deliver_files(host, local, 14, 37));
    probe->handled = 1;
    g_assert_true(deliver_files(host, local, 14, 37));
    g_assert_cmpint(probe->file_batches, ==, 2);
}

static gboolean secondary(Kit *host, GdkEventType type) {
    GdkEvent *event = gdk_event_new(type);
    event->button.window = g_object_ref(gtk_widget_get_window(host->canvas));
    event->button.button = GDK_BUTTON_SECONDARY;
    event->button.x = 42.5;
    event->button.y = 19.25;
    gboolean handled = FALSE;
    g_signal_emit_by_name(host->canvas, "event", event, &handled);
    gdk_event_free(event);
    return handled;
}

static void check_context(Kit *host, Probe *probe) {
    g_assert_false(secondary(host, GDK_BUTTON_PRESS));
    marki_context_bind(host, request_menu);
    g_assert_false(secondary(host, GDK_BUTTON_PRESS));
    probe->handled = 1;
    g_assert_true(secondary(host, GDK_BUTTON_PRESS));
    g_assert_false(secondary(host, GDK_2BUTTON_PRESS));
    g_assert_false(secondary(host, GDK_BUTTON_RELEASE));
    marki_context_bind(host, NULL);
    g_assert_false(secondary(host, GDK_BUTTON_PRESS));
    g_assert_cmpint(probe->menus, ==, 2);
}

static void pump(void) {
    for (int i = 0; i < 10; ++i) {
        while (marki_gtk_iteration()) {}
        g_usleep(5000);
    }
}

static gboolean state(AtkObject *object, AtkStateType flag) {
    AtkStateSet *states = atk_object_ref_state_set(object);
    gboolean present = atk_state_set_contains_state(states, flag);
    g_object_unref(states);
    return present;
}

static void check_editor(Kit *host) {
    g_assert_false(marki_edit(host, 1, "Bad", "", 1, 0, 0, 1));
    g_assert_true(marki_edit(host, 2, "Private", "private-value", 0, 0, 0, 1));
    marki_place(host, 20, 100, 210, 32, 0xffffff, 0);
    AtkObject *entry = gtk_widget_get_accessible(host->editor);
    g_assert_cmpint(atk_object_get_role(entry), ==, ATK_ROLE_PASSWORD_TEXT);
    char *text = atk_text_get_text(ATK_TEXT(entry), 0, -1);
    g_assert_true(!text || !strstr(text, "private-value"));
    g_free(text);
    marki_gtk_show_editor(host, 0);
    g_assert_false(gtk_editable_get_editable(GTK_EDITABLE(host->editor)));
    marki_gtk_show_editor(host, 1);
    g_assert_true(gtk_editable_get_editable(GTK_EDITABLE(host->editor)));
    text = marki_end_edit(host);
    g_assert_cmpstr(text, ==, "private-value");
    g_free(text);

    g_assert_true(marki_edit(host, 4, "Find", "文🌊A", 0, 1, 0, 0));
    marki_place(host, 20, 100, 210, 32, 0xffffff, 0);
    GtkEditable *input = GTK_EDITABLE(host->editor);
    int first, last;
    g_assert_true(gtk_editable_get_selection_bounds(input, &first, &last));
    g_assert_cmpint(first, ==, 0);
    g_assert_cmpint(last, ==, 3);
    gtk_editable_set_position(input, 1);
    g_signal_emit_by_name(input, "preedit-changed", "pin");
    marki_select_all(host);
    g_assert_false(gtk_editable_get_selection_bounds(input, &first, &last));
    g_signal_emit_by_name(input, "preedit-changed", "");
    marki_select_all(host);
    g_assert_true(input == GTK_EDITABLE(host->editor));
    g_assert_true(gtk_editable_get_selection_bounds(input, &first, &last));
    g_assert_cmpint(first, ==, 0);
    g_assert_cmpint(last, ==, 3);
    text = marki_end_edit(host);
    g_assert_cmpstr(text, ==, "文🌊A");
    g_free(text);

    for (int multiple = 0; multiple < 2; ++multiple) {
        g_assert_true(marki_edit(host, 3, "Fixed", "original", multiple, 0, 1, 0));
        marki_place(host, 20, 100, 210, 32, 0xffffff, 0);
        marki_gtk_show_editor(host, 0);
        marki_gtk_show_editor(host, 1);
        AtkObject *editor = gtk_widget_get_accessible(host->editor);
        g_assert_false(state(editor, ATK_STATE_EDITABLE));
        atk_editable_text_set_text_contents(ATK_EDITABLE_TEXT(editor), "rejected");
        text = marki_end_edit(host);
        g_assert_cmpstr(text, ==, "original");
        g_free(text);
    }
}

static void test_area(gboolean hosted) {
    Probe probe = {0};
    KitEvents events = { .owner = &probe, .paint = draw, .pointer = ignore_mouse, .change = ignore_text, .blur = ignore_blur };
    Kit *host = hosted ? marki_gtk_create(&probe, draw, ignore_mouse, ignore_text) :
        marki_create(&events, "kit-test", "Kit access", 450, 220, 100, 100);
    GtkWidget *window = host->window;
    GtkNotebook *pages = NULL;
    if (hosted) {
        window = gtk_window_new(GTK_WINDOW_TOPLEVEL);
        gtk_window_set_default_size(GTK_WINDOW(window), 450, 220);
        pages = GTK_NOTEBOOK(gtk_notebook_new());
        gtk_container_add(GTK_CONTAINER(window), GTK_WIDGET(pages));
        gtk_widget_set_margin_start(host->overlay, 17);
        gtk_notebook_append_page(pages, host->overlay, gtk_label_new("View"));
        gtk_notebook_append_page(pages, gtk_label_new("Other"), gtk_label_new("Other"));
    }
    marki_access_bind(host, &probe, perform);
    gtk_widget_show_all(window);
    gtk_widget_grab_focus(host->canvas);
    gdk_window_focus(gtk_widget_get_window(window), GDK_CURRENT_TIME);
    pump();
    g_assert_true(gtk_window_is_active(GTK_WINDOW(window)));
    check_context(host, &probe);
    check_files(host, &probe);
    cairo_surface_t *image = cairo_image_surface_create(CAIRO_FORMAT_ARGB32, 160, 80);
    cairo_t *context = cairo_create(image);
    for (int mode = 0; mode < 3; ++mode) {
        double width = marki_measure(NULL, context, "文件 Wi", 14.0, mode == 1, mode == 2);
        g_assert_cmpfloat(width, >, 0);
        g_assert_cmpfloat_with_epsilon(width, marki_measure(host, NULL, "文件 Wi", 14.0, mode == 1, mode == 2), 0.01);
    }
    g_assert_cmpfloat_with_epsilon(marki_measure(host, NULL, "iiii", 14, 0, 1),
                                   marki_measure(host, NULL, "WWWW", 14, 0, 1), 0.01);
    cairo_destroy(context);
    cairo_surface_destroy(image);
    AtkObject *root = g_object_ref(gtk_widget_get_accessible(host->canvas));
    g_assert_cmpint(probe.requested, ==, 0);
    g_assert_cmpint(atk_object_get_n_accessible_children(root), ==, 0);
    g_assert_cmpint(probe.requested, ==, 1);
    g_signal_connect(root, "children-changed::remove", G_CALLBACK(removed), &probe);

    KitAccessNode nodes[] = {
        { .serial = 1, .name = "Notes", .enabled = 1, .role = MARKI_ROLE_LIST, .x = 9, .y = 10, .w = 308, .h = 70 },
        { .serial = 2, .parent = 1, .name = "First", .enabled = 1, .role = MARKI_ROLE_ITEM, .index = 5, .count = 10000,
          .actions = (1 << MARKI_ACT_PRESS) | (1 << MARKI_ACT_FOCUS), .x = 11.25, .y = 25, .w = 99.5, .h = 21 },
        { .serial = 3, .parent = 1, .name = "Scroll", .enabled = 1, .role = MARKI_ROLE_SCROLL_BAR,
          .actions = (1 << MARKI_ACT_SET_VALUE), .maximum = 101, .current = 48, .step = 9, .w = 8, .h = 70 },
        { .serial = 4, .name = "Value", .value = "文📝本", .role = MARKI_ROLE_FIELD, .enabled = 1,
          .actions = (1 << MARKI_ACT_SET_TEXT), .x = 20, .y = 100, .w = 210, .h = 32 },
        { .serial = 5, .name = "Private", .value = "hidden", .role = MARKI_ROLE_FIELD, .password = 1, .enabled = 1 }
    };
    marki_access_update(host, nodes, G_N_ELEMENTS(nodes), 2);
    g_assert_cmpint(atk_object_get_n_accessible_children(root), ==, 3);
    AtkObject *list = atk_object_ref_accessible_child(root, 0);
    AtkObject *item = atk_object_ref_accessible_child(list, 0);
    AtkObject *bar = atk_object_ref_accessible_child(list, 1);
    AtkObject *field = atk_object_ref_accessible_child(root, 1);
    AtkObject *password = atk_object_ref_accessible_child(root, 2);
    g_assert_true(atk_object_get_parent(item) == list);
    g_assert_cmpint(atk_object_get_index_in_parent(bar), ==, 1);
    g_assert_cmpint(atk_object_get_role(item), ==, ATK_ROLE_LIST_ITEM);
    g_assert_cmpstr(atk_object_get_name(item), ==, "First");
    g_assert_true(state(item, ATK_STATE_FOCUSED));
    g_assert_true(atk_action_do_action(ATK_ACTION(item), 0));
    g_assert_cmpint(probe.action, ==, MARKI_ACT_PRESS);
    g_assert_cmpint(probe.serial, ==, 2);
    g_assert_true(atk_component_grab_focus(ATK_COMPONENT(item)));
    g_assert_cmpint(probe.action, ==, MARKI_ACT_FOCUS);
    g_assert_false(atk_action_do_action(ATK_ACTION(item), -1));
    g_assert_false(atk_action_do_action(ATK_ACTION(item), 2));
    g_assert_false(ATK_IS_VALUE(item));
    g_assert_true(ATK_IS_VALUE(bar));
    double current;
    atk_value_get_value_and_text(ATK_VALUE(bar), &current, NULL);
    g_assert_cmpfloat(current, ==, 48);
    atk_value_set_value(ATK_VALUE(bar), 65.25);
    g_assert_cmpint(probe.action, ==, MARKI_ACT_SET_VALUE);
    g_assert_cmpstr(probe.value, ==, "65.25");
    g_assert_cmpint(atk_text_get_character_count(ATK_TEXT(password)), ==, 0);
    char *part = atk_text_get_text(ATK_TEXT(field), 1, 2);
    g_assert_cmpstr(part, ==, "📝");
    g_free(part);
    atk_editable_text_set_text_contents(ATK_EDITABLE_TEXT(field), "新标题");
    g_assert_cmpint(probe.action, ==, MARKI_ACT_SET_TEXT);
    g_assert_cmpstr(probe.value, ==, "新标题");
    for (int mode = ATK_XY_SCREEN; mode <= ATK_XY_PARENT; ++mode) {
        int ox, oy, x, y, w, h;
        atk_component_get_extents(ATK_COMPONENT(root), &ox, &oy, &w, &h, ATK_XY_WINDOW);
        if (hosted) { g_assert_cmpint(ox, >=, 17); g_assert_cmpint(oy, >, 0); }
        if (mode == ATK_XY_SCREEN) atk_component_get_extents(ATK_COMPONENT(root), &ox, &oy, &w, &h, mode);
        if (mode == ATK_XY_PARENT) { ox = -9; oy = -10; }
        atk_component_get_extents(ATK_COMPONENT(item), &x, &y, &w, &h, mode);
        g_assert_cmpint(x, ==, ox + 11);
        g_assert_cmpint(y, ==, oy + 25);
        g_assert_cmpint(w, ==, 100);
        g_assert_cmpint(h, ==, 21);
        AtkObject *hit = atk_component_ref_accessible_at_point(ATK_COMPONENT(list), x + 4, y + 5, mode);
        g_assert_true(hit == item);
        g_object_unref(hit);
    }
    if (hosted) {
        gtk_notebook_set_current_page(pages, 1);
        pump();
        g_assert_false(state(item, ATK_STATE_SHOWING));
        g_assert_false(atk_action_do_action(ATK_ACTION(item), 0));
        gtk_notebook_set_current_page(pages, 0);
        pump();
    }
    nodes[1].selected = 1;
    nodes[1].name = "Updated";
    nodes[2].current = 65.25;
    nodes[3].native_editor = 1;
    marki_access_update(host, nodes, G_N_ELEMENTS(nodes), 0);
    AtkObject *again = atk_selection_ref_selection(ATK_SELECTION(list), 0);
    g_assert_true(again == item);
    g_object_unref(again);
    probe.action = 0;
    g_assert_false(atk_selection_add_selection(ATK_SELECTION(list), -1));
    g_assert_false(atk_selection_add_selection(ATK_SELECTION(list), 1)); // Scrollbar
    g_assert_true(atk_selection_add_selection(ATK_SELECTION(list), 0));
    g_assert_cmpint(probe.action, ==, 0);
    g_assert_true(atk_action_do_action(ATK_ACTION(item), 0));
    g_assert_cmpint(probe.action, ==, MARKI_ACT_PRESS);
    g_assert_cmpstr(atk_object_get_name(item), ==, "Updated");
    g_assert_true(state(field, ATK_STATE_DEFUNCT));
    g_assert_cmpint(atk_object_get_n_accessible_children(root), ==, 2);
    // The password field shifted one place and is still the same accessible.
    g_assert_cmpint(probe.removed, ==, 1);
    g_assert_cmpint(atk_object_get_index_in_parent(password), ==, 1);
    g_assert_cmpint(probe.requested, ==, 1);
    check_editor(host);

    nodes[1].serial = 6;
    marki_access_update(host, nodes, G_N_ELEMENTS(nodes), 0);
    g_assert_true(state(item, ATK_STATE_DEFUNCT));
    g_assert_false(atk_action_do_action(ATK_ACTION(item), 0));
    g_assert_null(atk_object_get_parent(item));
    if (!hosted) gtk_widget_destroy(window); // GTK can destroy the canvas before the Kotlin close callback.
    marki_destroy(host);
    g_assert_true(state(bar, ATK_STATE_DEFUNCT));
    g_assert_cmpint(atk_object_get_n_accessible_children(root), ==, 0);
    g_assert_true(state(list, ATK_STATE_DEFUNCT));
    g_assert_false(atk_selection_add_selection(ATK_SELECTION(list), 0));
    g_assert_null(atk_object_ref_accessible_child(list, 0));
    if (hosted) gtk_widget_destroy(window);
    g_object_unref(password);
    g_object_unref(field);
    g_object_unref(item);
    g_object_unref(list);
    g_object_unref(bar);
    g_object_unref(root);
    g_free(probe.value);
}

static void test_rebind(void) {
    Probe first = {0}, second = {0};
    GtkWidget *widget = marki_gtk_area_create();
    marki_gtk_area_bind(widget, &first, perform);
    KitAccessNode field = {
        .serial = 1, .name = "Body", .enabled = 1, .role = MARKI_ROLE_FIELD, .multiline = 1,
        .value = "alpha beta\n📝第二行", .actions = 1 << MARKI_ACT_SET_TEXT
    };
    // The application can start keyboard navigation before there is an AT-SPI client.
    marki_gtk_area_update(widget, &field, 1, 0);
    AtkObject *root = gtk_widget_get_accessible(widget);
    AtkObject *old = atk_object_ref_accessible_child(root, 0);
    g_assert_cmpint(first.requested, ==, 0);
    int start, end;
    char *part = atk_text_get_string_at_offset(ATK_TEXT(old), 2, ATK_TEXT_GRANULARITY_WORD, &start, &end);
    g_assert_cmpstr(part, ==, "alpha ");
    g_free(part);
    part = atk_text_get_string_at_offset(ATK_TEXT(old), 12, ATK_TEXT_GRANULARITY_LINE, &start, &end);
    g_assert_cmpint(start, ==, 11);
    g_assert_cmpint(end, ==, 15);
    g_assert_cmpstr(part, ==, "📝第二行");
    g_free(part);
    marki_gtk_area_bind(widget, &second, perform);
    g_assert_true(state(old, ATK_STATE_DEFUNCT));
    g_assert_cmpint(atk_text_get_character_count(ATK_TEXT(old)), ==, 0);
    g_assert_cmpint(atk_object_get_n_accessible_children(root), ==, 0);
    g_assert_cmpint(second.requested, ==, 1);
    marki_gtk_area_update(widget, &field, 1, 0);
    AtkObject *next = atk_object_ref_accessible_child(root, 0);
    g_assert_true(old != next);
    marki_gtk_area_release(widget);
    g_assert_true(state(next, ATK_STATE_DEFUNCT));
    g_object_unref(next);
    g_object_unref(old);
}

static void check_chooser_setup(void) {
    GtkWidget *open = gtk_file_chooser_dialog_new("Open", NULL, GTK_FILE_CHOOSER_ACTION_OPEN,
        "_Cancel", GTK_RESPONSE_CANCEL, "_Open", GTK_RESPONSE_ACCEPT, NULL);
    GtkFileChooser *chooser = GTK_FILE_CHOOSER(open);
    GtkFileFilter *filter = gtk_file_filter_new();
    gtk_file_filter_add_pattern(filter, "*.pdf");
    gtk_file_chooser_add_filter(chooser, filter);
    gtk_file_chooser_set_select_multiple(chooser, TRUE);
    marki_gtk_prepare_chooser(open);
    marki_gtk_prepare_chooser(open);
    g_assert_true(gtk_file_chooser_get_select_multiple(chooser));
    g_assert_true(gtk_file_chooser_get_filter(chooser) == filter);
    g_assert_cmpuint(g_signal_handlers_disconnect_by_func(open, marki_gtk_chooser_focus, NULL), ==, 1);
    gtk_widget_destroy(open);

    GtkWidget *save = gtk_file_chooser_dialog_new("Save", NULL, GTK_FILE_CHOOSER_ACTION_SAVE,
        "_Cancel", GTK_RESPONSE_CANCEL, "_Save", GTK_RESPONSE_ACCEPT, NULL);
    chooser = GTK_FILE_CHOOSER(save);
    GtkWidget *option = gtk_check_button_new_with_label("Include comments");
    gtk_file_chooser_set_extra_widget(chooser, option);
    gtk_file_chooser_set_do_overwrite_confirmation(chooser, TRUE);
    gtk_file_chooser_set_current_name(chooser, "记录.pdf");
    marki_gtk_prepare_chooser(save);
    g_assert_true(gtk_file_chooser_get_extra_widget(chooser) == option);
    g_assert_true(gtk_file_chooser_get_do_overwrite_confirmation(chooser));
    char *name = gtk_file_chooser_get_current_name(chooser);
    g_assert_cmpstr(name, ==, "记录.pdf");
    g_free(name);
    g_assert_cmpuint(g_signal_handlers_disconnect_by_func(save, marki_gtk_chooser_focus, NULL), ==, 1);
    gtk_widget_destroy(save);
    g_print("GTK chooser registration, filter, multiple selection and save options OK\n");
}

int main(void) {
    g_assert_true(gtk_init_check(NULL, NULL));
    check_chooser_setup();
    test_rebind();
    test_area(FALSE);
    test_area(TRUE);
    g_print("GTK standalone and embedded ATK checks passed\n");
    return 0;
}

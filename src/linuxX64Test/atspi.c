// An external client. No application bindings or in-process test hooks.
#include <marki/testing/atspi-client.h>
#include <locale.h>

static void check_list(AtspiAccessible *app) {
    AtspiAccessible *second = expect(app, ATSPI_ROLE_LIST_ITEM, "读书摘记");
    AtspiAccessible *list = atspi_accessible_get_parent(second, NULL);
    g_assert_nonnull(list);
    AtspiSelection *selection = atspi_accessible_get_selection_iface(list);
    g_assert_nonnull(selection);
    int index = atspi_accessible_get_index_in_parent(second, NULL);
    g_assert_true(atspi_selection_select_child(selection, index, NULL));
    for (int i = 0; i < 100 && !state(second, ATSPI_STATE_SELECTED); ++i) tick();
    g_assert_true(state(second, ATSPI_STATE_SELECTED));
    g_assert_cmpint(atspi_selection_get_n_selected_children(selection, NULL), ==, 1);
    g_object_unref(selection);
    g_object_unref(list);
    g_object_unref(second);

    AtspiAccessible *bar = expect(app, ATSPI_ROLE_SCROLL_BAR, NULL);
    AtspiValue *value = atspi_accessible_get_value_iface(bar);
    g_assert_nonnull(value);
    double max = atspi_value_get_maximum_value(value, NULL);
    g_assert_cmpfloat(max, >, atspi_value_get_current_value(value, NULL));
    g_assert_true(atspi_value_set_current_value(value, max, NULL));
    for (int i = 0; i < 100 && atspi_value_get_current_value(value, NULL) < max; ++i) tick();
    g_assert_cmpfloat(atspi_value_get_current_value(value, NULL), ==, max);
    g_object_unref(value);
    g_object_unref(bar);
    g_print("AT-SPI selection and scroll value OK\n");
}

static void check_editor(AtspiAccessible *app) {
    AtspiAccessible *add = expect(app, ATSPI_ROLE_PUSH_BUTTON, "新建");
    AtspiRect *rect = box(add, ATSPI_COORD_TYPE_WINDOW);
    AtspiAccessible *parent = atspi_accessible_get_parent(add, NULL);
    AtspiComponent *component = atspi_accessible_get_component_iface(parent);
    AtspiAccessible *hit = atspi_component_get_accessible_at_point(component, rect->x + 2, rect->y + 2,
                                                                    ATSPI_COORD_TYPE_WINDOW, NULL);
    g_assert_true(hit == add);
    g_object_unref(hit);
    g_object_unref(component);
    g_object_unref(parent);
    g_free(rect);
    click(add);
    g_object_unref(add);
    AtspiAccessible *note = expect(app, ATSPI_ROLE_LIST_ITEM, "新便笺");
    g_assert_true(state(note, ATSPI_STATE_SELECTED));
    g_object_unref(note);

    AtspiAccessible *title = expect(app, ATSPI_ROLE_ENTRY, "标题");
    AtspiEditableText *edit = atspi_accessible_get_editable_text_iface(title);
    g_assert_nonnull(edit);
    const char *text = "测试 📝";
    g_assert_true(atspi_editable_text_set_text_contents(edit, text, NULL));
    g_object_unref(edit);
    note = expect(app, ATSPI_ROLE_LIST_ITEM, text);
    g_object_unref(note);
    AtspiRect *before = box(title, ATSPI_COORD_TYPE_SCREEN);
    component = atspi_accessible_get_component_iface(title);
    g_assert_true(atspi_component_grab_focus(component, NULL));
    g_object_unref(component);

    // The GtkEntry is an overlay sibling. Only the native editor owns the text and focus now.
    AtspiAccessible *editor = NULL;
    for (int i = 0; i < 100; ++i) {
        tick();
        editor = find(app, ATSPI_ROLE_TEXT, "标题", 0);
        if (!editor) editor = find(app, ATSPI_ROLE_ENTRY, "标题", 0);
        if (editor && editor != title && state(editor, ATSPI_STATE_FOCUSED)) break;
        g_clear_object(&editor);
    }
    if (!editor) find(app, ATSPI_ROLE_INVALID, NULL, 0);
    g_assert_nonnull(editor);
    AtspiRect *after = box(editor, ATSPI_COORD_TYPE_SCREEN);
    g_assert_cmpint(abs(before->x - after->x), <=, 1);
    g_assert_cmpint(abs(before->y - after->y), <=, 1);
    g_assert_cmpint(abs(before->width - after->width), <=, 1);
    g_assert_cmpint(abs(before->height - after->height), <=, 1);
    AtspiText *native_text = atspi_accessible_get_text_iface(editor);
    char *entered = atspi_text_get_text(native_text, 0, -1, NULL);
    g_assert_cmpstr(entered, ==, text);
    g_print("AT-SPI button, hit testing, text and native focus OK at %d,%d %dx%d\n",
            after->x, after->y, after->width, after->height);
    g_free(entered);
    g_free(after);
    g_free(before);
    g_object_unref(native_text);
    g_object_unref(editor);
    g_object_unref(title);
}

static void change_range(AtspiAccessible *app, AtspiRole role, const char *name, AtspiStateType axis, double target) {
    AtspiAccessible *node = expect(app, role, name);
    g_assert_true(state(node, axis));
    AtspiValue *control = atspi_accessible_get_value_iface(node);
    g_assert_nonnull(control);
    g_assert_true(atspi_value_set_current_value(control, target, NULL));
    for (int i = 0; i < 100 && atspi_value_get_current_value(control, NULL) != target; ++i) tick();
    g_assert_cmpfloat(atspi_value_get_current_value(control, NULL), ==, target);
    g_object_unref(control);
    g_object_unref(node);
}

static void check_example(AtspiAccessible *app) {
    AtspiAccessible *theme = expect(app, ATSPI_ROLE_PUSH_BUTTON, "外观");
    AtspiAction *old_action = atspi_accessible_get_action_iface(theme);
    click(theme);
    AtspiAccessible *example = expect(app, ATSPI_ROLE_MENU_ITEM, "输入与列表");
    g_assert_null(find(app, ATSPI_ROLE_PUSH_BUTTON, "新建", 0));
    g_assert_false(atspi_action_do_action(old_action, 0, NULL));
    g_object_unref(old_action);
    g_object_unref(theme);
    AtspiAccessible *disabled = expect(app, ATSPI_ROLE_MENU_ITEM, "清除参考路径");
    g_assert_false(state(disabled, ATSPI_STATE_ENABLED));
    g_object_unref(disabled);
    click(example);
    g_object_unref(example);

    change_range(app, ATSPI_ROLE_SPLIT_PANE, "调整列表宽度", ATSPI_STATE_VERTICAL, 265.0);
    change_range(app, ATSPI_ROLE_SCROLL_BAR, "横向滚动刻度", ATSPI_STATE_HORIZONTAL, 90.0);
    g_print("AT-SPI splitter and horizontal scrollbar values OK\n");
    AtspiAccessible *list = expect(app, ATSPI_ROLE_LIST, "一万行");
    int count = atspi_accessible_get_child_count(list, NULL);
    g_assert_cmpint(count, >, 3);
    g_assert_cmpint(count, <, 30);
    AtspiAccessible *neighbor = NULL;
    for (int i = 0; i < count; ++i) {
        AtspiAccessible *row = atspi_accessible_get_child_at_index(list, i, NULL);
        if (atspi_accessible_get_role(row, NULL) == ATSPI_ROLE_LIST_ITEM && !state(row, ATSPI_STATE_SHOWING)) {
            neighbor = row;
            break;
        }
        g_object_unref(row);
    }
    g_assert_nonnull(neighbor);
    GHashTable *attributes = atspi_accessible_get_attributes(neighbor, NULL);
    g_assert_cmpstr(g_hash_table_lookup(attributes, "setsize"), ==, "10000");
    g_hash_table_unref(attributes);
    AtspiComponent *component = atspi_accessible_get_component_iface(neighbor);
    g_assert_true(atspi_component_scroll_to(component, ATSPI_SCROLL_ANYWHERE, NULL));
    for (int i = 0; i < 100 && !state(neighbor, ATSPI_STATE_SHOWING); ++i) tick();
    g_assert_true(state(neighbor, ATSPI_STATE_SHOWING));
    g_object_unref(component);
    g_object_unref(neighbor);
    g_object_unref(list);

    AtspiAccessible *fixed = expect(app, ATSPI_ROLE_ENTRY, "只读内容");
    g_assert_false(state(fixed, ATSPI_STATE_EDITABLE));
    AtspiText *text = atspi_accessible_get_text_iface(fixed);
    char *value = atspi_text_get_text(text, 0, -1, NULL);
    g_assert_cmpstr(value, ==, "第 1 行");
    g_free(value);
    g_object_unref(text);
    g_object_unref(fixed);
    AtspiAccessible *password = expect(app, ATSPI_ROLE_PASSWORD_TEXT, "安全输入");
    AtspiEditableText *edit = atspi_accessible_get_editable_text_iface(password);
    g_assert_true(atspi_editable_text_set_text_contents(edit, "only a test", NULL));
    tick();
    text = atspi_accessible_get_text_iface(password);
    g_assert_cmpint(atspi_text_get_character_count(text, NULL), ==, 0);
    g_object_unref(text);
    g_object_unref(edit);
    g_object_unref(password);
    g_print("AT-SPI modal menu, virtualized reveal, read-only and protected fields OK\n");
}

// Use a single client throughout. The X11 helper must not close the chooser
// until this process has actually seen it through AT-SPI.
static void check_picker(AtspiAccessible *app, const char *button_name, const char *title, const char *expected) {
    const char *ready = g_getenv("MARKI_TEST_CHOOSER_READY");
    // Select once, then reopen and cancel. Both must show the same exact path.
    for (int attempt = 0; attempt < 2; ++attempt) {
        AtspiAccessible *button = expect(app, ATSPI_ROLE_PUSH_BUTTON, button_name);
        click(button);
        g_object_unref(button);
        AtspiAccessible *dialog = expect(app, ATSPI_ROLE_FILE_CHOOSER, title);
        for (int i = 0; i < 100 && !state(dialog, ATSPI_STATE_SHOWING); ++i) tick();
        g_assert_true(state(dialog, ATSPI_STATE_SHOWING));
        if (ready) {
            g_assert_true(g_file_set_contents(ready, "", 0, NULL));
            // On bare Xvfb the parent stays inactive until the driver restores focus.
            for (int i = 0; i < 120 && g_file_test(ready, G_FILE_TEST_EXISTS); ++i) tick();
            g_assert_false(g_file_test(ready, G_FILE_TEST_EXISTS));
        }
        for (int i = 0; i < 120 && state(dialog, ATSPI_STATE_SHOWING); ++i) tick();
        g_assert_false(state(dialog, ATSPI_STATE_SHOWING));
        g_object_unref(dialog);
        AtspiAccessible *caption = expect(app, ATSPI_ROLE_STATIC, expected);
        char *path = atspi_accessible_get_name(caption, NULL);
        g_assert_cmpstr(path, ==, expected);
        g_free(path);
        g_object_unref(caption);
    }
    g_print("Native picker selection and cancellation OK for %s\n", expected);
}

int main(int argc, char **argv) {
    setlocale(LC_CTYPE, ""); // Keep non-ASCII picker paths readable in GLib diagnostics.
    g_assert_true(argc >= 2 && argc <= 4);
    g_assert_cmpint(atspi_init(), ==, 0);
    AtspiAccessible *app = application(atoi(argv[1]));
    if (argc == 4) check_picker(app, "选择文件…", "选择参考文件", argv[3]);
    check_list(app);
    check_editor(app);
    check_example(app);
    if (argc >= 3) check_picker(app, "选择文件夹", "选择示例文件夹", argv[2]);
    g_object_unref(app);
    atspi_exit();
    return 0;
}
